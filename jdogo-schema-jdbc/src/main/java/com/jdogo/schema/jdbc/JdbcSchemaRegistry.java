package com.jdogo.schema.jdbc;

import com.jdogo.schema.FieldDefinition;
import com.jdogo.schema.FieldType;
import com.jdogo.schema.SchemaDefinition;
import com.jdogo.schema.SchemaRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.*;
import java.util.*;

/**
 * Enterprise JDBC-backed persistent SchemaRegistry supporting SQL databases
 * (H2, PostgreSQL, MySQL) with automated schema version history and DDL initialization.
 */
public class JdbcSchemaRegistry implements SchemaRegistry {

    private static final Logger log = LoggerFactory.getLogger(JdbcSchemaRegistry.class);

    private final DataSource dataSource;

    public JdbcSchemaRegistry(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "DataSource cannot be null");
        initializeTables();
    }

    public static JdbcSchemaRegistry create(DataSource dataSource) {
        return new JdbcSchemaRegistry(dataSource);
    }

    private void initializeTables() {
        String createSchemasTable = """
            CREATE TABLE IF NOT EXISTS jdogo_schemas (
                id VARCHAR(128) PRIMARY KEY,
                name VARCHAR(128) NOT NULL,
                version INT NOT NULL,
                fingerprint VARCHAR(64) NOT NULL,
                created_at BIGINT NOT NULL
            );
        """;

        String createFieldsTable = """
            CREATE TABLE IF NOT EXISTS jdogo_schema_fields (
                schema_id VARCHAR(128) NOT NULL,
                name VARCHAR(128) NOT NULL,
                field_type VARCHAR(32) NOT NULL,
                required BOOLEAN NOT NULL,
                field_order INT NOT NULL,
                alias VARCHAR(128),
                default_value VARCHAR(512),
                PRIMARY KEY (schema_id, name)
            );
        """;

        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute(createSchemasTable);
            stmt.execute(createFieldsTable);
            log.debug("Initialized JDogo schema registry database tables.");
        } catch (SQLException e) {
            log.error("Failed to initialize JDogo schema registry tables", e);
            throw new RuntimeException("Failed to initialize database tables", e);
        }
    }

    @Override
    public void register(SchemaDefinition schema) {
        Objects.requireNonNull(schema, "Schema cannot be null");
        if (contains(schema.getId())) {
            log.debug("Schema {} is already registered, skipping insert.", schema.getId());
            return;
        }

        String insertSchemaSql = """
            INSERT INTO jdogo_schemas (id, name, version, fingerprint, created_at)
            VALUES (?, ?, ?, ?, ?);
        """;

        String insertFieldSql = """
            INSERT INTO jdogo_schema_fields (schema_id, name, field_type, required, field_order, alias, default_value)
            VALUES (?, ?, ?, ?, ?, ?, ?);
        """;

        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(insertSchemaSql)) {
                    ps.setString(1, schema.getId());
                    ps.setString(2, schema.getName());
                    ps.setInt(3, schema.getVersion());
                    ps.setString(4, schema.getFingerprint());
                    ps.setLong(5, System.currentTimeMillis());
                    ps.executeUpdate();
                }

                try (PreparedStatement ps = conn.prepareStatement(insertFieldSql)) {
                    for (int i = 0; i < schema.getFields().size(); i++) {
                        FieldDefinition f = schema.getFields().get(i);
                        ps.setString(1, schema.getId());
                        ps.setString(2, f.getName());
                        ps.setString(3, f.getType().name());
                        ps.setBoolean(4, f.isOptional());
                        ps.setInt(5, i);
                        ps.setString(6, f.getAlias());
                        ps.setString(7, f.getDefaultValue() != null ? String.valueOf(f.getDefaultValue()) : null);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }

                conn.commit();
                log.info("Registered schema {} (version {}) in database.", schema.getName(), schema.getVersion());
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            log.error("Failed to register schema {}", schema.getId(), e);
            throw new RuntimeException("Database error registering schema", e);
        }
    }

    @Override
    public Optional<SchemaDefinition> findById(String id) {
        String sql = "SELECT name, version FROM jdogo_schemas WHERE id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String name = rs.getString("name");
                    int version = rs.getInt("version");
                    List<FieldDefinition> fields = loadFields(conn, id);
                    return Optional.of(new SchemaDefinition(id, name, version, fields));
                }
            }
        } catch (SQLException e) {
            log.error("Failed to find schema by id {}", id, e);
        }
        return Optional.empty();
    }

    @Override
    public Optional<SchemaDefinition> findByFingerprint(String fingerprint) {
        String sql = "SELECT id, name, version FROM jdogo_schemas WHERE fingerprint = ? ORDER BY version DESC";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, fingerprint);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String id = rs.getString("id");
                    String name = rs.getString("name");
                    int version = rs.getInt("version");
                    List<FieldDefinition> fields = loadFields(conn, id);
                    return Optional.of(new SchemaDefinition(id, name, version, fields));
                }
            }
        } catch (SQLException e) {
            log.error("Failed to find schema by fingerprint {}", fingerprint, e);
        }
        return Optional.empty();
    }

    @Override
    public Optional<SchemaDefinition> findLatest(String schemaName) {
        String sql = "SELECT id, name, version FROM jdogo_schemas WHERE name = ? ORDER BY version DESC";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, schemaName);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String id = rs.getString("id");
                    String name = rs.getString("name");
                    int version = rs.getInt("version");
                    List<FieldDefinition> fields = loadFields(conn, id);
                    return Optional.of(new SchemaDefinition(id, name, version, fields));
                }
            }
        } catch (SQLException e) {
            log.error("Failed to find latest schema for {}", schemaName, e);
        }
        return Optional.empty();
    }

    @Override
    public boolean contains(String id) {
        String sql = "SELECT 1 FROM jdogo_schemas WHERE id = ?";
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            log.error("Failed to check schema existence {}", id, e);
            return false;
        }
    }

    @Override
    public void clear() {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("DELETE FROM jdogo_schema_fields");
            stmt.executeUpdate("DELETE FROM jdogo_schemas");
            log.debug("Cleared all schemas from database registry.");
        } catch (SQLException e) {
            log.error("Failed to clear schema registry tables", e);
            throw new RuntimeException("Failed to clear tables", e);
        }
    }

    private List<FieldDefinition> loadFields(Connection conn, String schemaId) throws SQLException {
        String sql = "SELECT name, field_type, required, field_order, alias, default_value FROM jdogo_schema_fields WHERE schema_id = ? ORDER BY field_order ASC";
        List<FieldDefinition> fields = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, schemaId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString("name");
                    FieldType type = FieldType.valueOf(rs.getString("field_type"));
                    boolean optional = rs.getBoolean("required");
                    int order = rs.getInt("field_order");
                    String alias = rs.getString("alias");
                    String defaultValue = rs.getString("default_value");

                    fields.add(new FieldDefinition(name, type, optional, defaultValue, alias, null, null));
                }
            }
        }
        return fields;
    }
}
