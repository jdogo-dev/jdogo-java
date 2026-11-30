package com.jdogo.context.store.sqlite;

import com.jdogo.context.core.ContextSnapshot;
import com.jdogo.context.store.ContextStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.*;
import java.util.*;

/**
 * Embedded ACID SQLite / JDBC implementation of ContextStore.
 * Designed for local edge agents, embedded offline runtimes, and desktop agent state persistence.
 */
public class SqliteContextStore implements ContextStore {

    private static final Logger log = LoggerFactory.getLogger(SqliteContextStore.class);

    private final ConnectionProvider connectionProvider;

    public interface ConnectionProvider {
        Connection getConnection() throws SQLException;
    }

    public SqliteContextStore(ConnectionProvider connectionProvider) {
        this.connectionProvider = Objects.requireNonNull(connectionProvider, "connectionProvider required");
        initSchema();
    }

    public SqliteContextStore(DataSource dataSource) {
        this(dataSource::getConnection);
    }

    public static SqliteContextStore open(String jdbcUrl) {
        return new SqliteContextStore(() -> DriverManager.getConnection(jdbcUrl));
    }

    public static SqliteContextStore open(String jdbcUrl, String user, String password) {
        return new SqliteContextStore(() -> DriverManager.getConnection(jdbcUrl, user, password));
    }

    private void initSchema() {
        String ddl = """
                CREATE TABLE IF NOT EXISTS jdogo_context_snapshots (
                    tenant_id VARCHAR(128) NOT NULL,
                    context_id VARCHAR(128) NOT NULL,
                    version BIGINT NOT NULL,
                    created_at BIGINT NOT NULL,
                    state_hash VARCHAR(64) NOT NULL,
                    wire_format TEXT NOT NULL,
                    PRIMARY KEY (tenant_id, context_id, version)
                );
                """;
        try (Connection conn = connectionProvider.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute(ddl);
        } catch (SQLException e) {
            throw new RuntimeException("Failed to initialize SQLite context store schema: " + e.getMessage(), e);
        }
    }

    @Override
    public void save(ContextSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot required");
        String sql = """
                MERGE INTO jdogo_context_snapshots (tenant_id, context_id, version, created_at, state_hash, wire_format)
                KEY (tenant_id, context_id, version)
                VALUES (?, ?, ?, ?, ?, ?);
                """;

        // Fallback for standard SQL if MERGE is not supported by target dialect
        String insertOrReplaceSql = """
                INSERT INTO jdogo_context_snapshots (tenant_id, context_id, version, created_at, state_hash, wire_format)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, context_id, version) DO UPDATE SET
                    created_at = excluded.created_at,
                    state_hash = excluded.state_hash,
                    wire_format = excluded.wire_format;
                """;

        try (Connection conn = connectionProvider.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(insertOrReplaceSql)) {
                bindSnapshot(ps, snapshot);
                ps.executeUpdate();
            } catch (SQLException ex) {
                // Try standard MERGE or basic DELETE + INSERT
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM jdogo_context_snapshots WHERE tenant_id = ? AND context_id = ? AND version = ?")) {
                    del.setString(1, snapshot.getTenantId());
                    del.setString(2, snapshot.getContextId());
                    del.setLong(3, snapshot.getVersion());
                    del.executeUpdate();
                }
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO jdogo_context_snapshots (tenant_id, context_id, version, created_at, state_hash, wire_format) VALUES (?, ?, ?, ?, ?, ?)")) {
                    bindSnapshot(ins, snapshot);
                    ins.executeUpdate();
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save snapshot to SQLite store: " + e.getMessage(), e);
        }
    }

    private void bindSnapshot(PreparedStatement ps, ContextSnapshot snapshot) throws SQLException {
        ps.setString(1, snapshot.getTenantId());
        ps.setString(2, snapshot.getContextId());
        ps.setLong(3, snapshot.getVersion());
        ps.setLong(4, snapshot.getTimestamp());
        ps.setString(5, snapshot.getStateHash());
        ps.setString(6, snapshot.toWireFormat());
    }

    @Override
    public Optional<ContextSnapshot> load(String tenantId, String contextId) {
        String sql = """
                SELECT wire_format FROM jdogo_context_snapshots
                WHERE tenant_id = ? AND context_id = ?
                ORDER BY version DESC LIMIT 1;
                """;
        try (Connection conn = connectionProvider.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            ps.setString(2, contextId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String wire = rs.getString(1);
                    return Optional.of(ContextSnapshot.fromWireFormat(wire));
                }
            }
        } catch (Exception e) {
            log.error("Failed to load latest snapshot from SQLite store: {}", e.getMessage());
        }
        return Optional.empty();
    }

    @Override
    public Optional<ContextSnapshot> loadVersion(String tenantId, String contextId, long version) {
        String sql = """
                SELECT wire_format FROM jdogo_context_snapshots
                WHERE tenant_id = ? AND context_id = ? AND version = ?;
                """;
        try (Connection conn = connectionProvider.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            ps.setString(2, contextId);
            ps.setLong(3, version);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String wire = rs.getString(1);
                    return Optional.of(ContextSnapshot.fromWireFormat(wire));
                }
            }
        } catch (Exception e) {
            log.error("Failed to load historical snapshot v{} from SQLite store: {}", version, e.getMessage());
        }
        return Optional.empty();
    }

    @Override
    public List<String> listContexts(String tenantId) {
        String sql = "SELECT DISTINCT context_id FROM jdogo_context_snapshots WHERE tenant_id = ? ORDER BY context_id ASC;";
        List<String> list = new ArrayList<>();
        try (Connection conn = connectionProvider.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(rs.getString(1));
                }
            }
        } catch (SQLException e) {
            log.error("Failed to list contexts for tenant {}: {}", tenantId, e.getMessage());
        }
        return list;
    }

    @Override
    public boolean delete(String tenantId, String contextId) {
        String sql = "DELETE FROM jdogo_context_snapshots WHERE tenant_id = ? AND context_id = ?;";
        try (Connection conn = connectionProvider.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tenantId);
            ps.setString(2, contextId);
            int rows = ps.executeUpdate();
            return rows > 0;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to delete context: " + e.getMessage(), e);
        }
    }

    @Override
    public void clear() {
        try (Connection conn = connectionProvider.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("DELETE FROM jdogo_context_snapshots;");
        } catch (SQLException e) {
            throw new RuntimeException("Failed to clear context store: " + e.getMessage(), e);
        }
    }

    public void vacuumCompaction() {
        try (Connection conn = connectionProvider.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("VACUUM;");
        } catch (SQLException ignored) {
            // Ignore if engine does not support VACUUM
        }
    }
}
