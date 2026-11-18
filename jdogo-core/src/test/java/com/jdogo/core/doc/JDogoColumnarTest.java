package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class JDogoColumnarTest {

    @Test
    public void testColumnarBatchReading() {
        String jdogoText = """
        @id,name,score,active,status
        1,Alice,95.5,true,Gold
        2,Bob,88.0,false,Silver
        3,Charlie,72.3,true,~
        """.trim();

        JDogoColumnarBatch batch = JDogoColumnarReader.read(jdogoText);

        assertThat(batch.rowCount()).isEqualTo(3);
        assertThat(batch.columnCount()).isEqualTo(5);
        assertThat(batch.columnNames()).containsExactly("id", "name", "score", "active", "status");

        // Test typed primitive accessors
        assertThat(batch.getInt("id", 0)).isEqualTo(1);
        assertThat(batch.getInt("id", 1)).isEqualTo(2);
        assertThat(batch.getInt("id", 2)).isEqualTo(3);

        assertThat(batch.getString("name", 0)).isEqualTo("Alice");
        assertThat(batch.getString("name", 1)).isEqualTo("Bob");

        assertThat(batch.getDouble("score", 0)).isEqualTo(95.5);
        assertThat(batch.getDouble("score", 1)).isEqualTo(88.0);

        assertThat(batch.getBoolean("active", 0)).isTrue();
        assertThat(batch.getBoolean("active", 1)).isFalse();

        // Test null handling
        assertThat(batch.isNull("status", 0)).isFalse();
        assertThat(batch.getString("status", 0)).isEqualTo("Gold");
        assertThat(batch.isNull("status", 2)).isTrue();
        assertThat(batch.getString("status", 2)).isNull();

        // Direct primitive arrays (zero-copy for Arrow / ML vectors)
        int[] idCol = batch.getIntColumn("id");
        assertThat(idCol).containsExactly(1, 2, 3);

        double[] scoreCol = batch.getDoubleColumn("score");
        assertThat(scoreCol).containsExactly(95.5, 88.0, 72.3);

        // Columnar map
        Map<String, Object> map = batch.toColumnarMap();
        assertThat(map.get("id")).isInstanceOf(int[].class);
        assertThat(map.get("score")).isInstanceOf(double[].class);

        // Lossless conversion back to rows
        List<Map<String, Object>> rows = batch.toRowMaps();
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).get("name")).isEqualTo("Alice");
        assertThat(rows.get(2).get("status")).isNull();
    }

    @Test
    public void testInputStreamColumnarStreaming() throws IOException {
        String jdogoText = """
        @item,price,qty
        Apple,1.25,10
        Orange,0.85,25
        """.trim();

        ByteArrayInputStream in = new ByteArrayInputStream(jdogoText.getBytes(StandardCharsets.UTF_8));
        JDogoColumnarBatch batch = JDogoColumnarReader.read(in);

        assertThat(batch.rowCount()).isEqualTo(2);
        assertThat(batch.getString("item", 0)).isEqualTo("Apple");
        assertThat(batch.getDouble("price", 0)).isEqualTo(1.25);
        assertThat(batch.getInt("qty", 0)).isEqualTo(10);
    }
}
