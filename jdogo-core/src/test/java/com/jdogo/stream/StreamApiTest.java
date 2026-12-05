package com.jdogo.stream;

import com.jdogo.JDogo;
import com.jdogo.api.exception.JDogoDeserializationException;
import com.jdogo.api.exception.SecurityLimitExceededException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamApiTest {

    private static List<Map<String, Object>> rows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", i);
            r.put("name", "n" + i);
            r.put("score", i + 0.25);
            rows.add(r);
        }
        return rows;
    }

    @Test
    void writerWritesWhatEncodeWrites() throws Exception {
        StringWriter sw = new StringWriter();
        try (StreamWriter w = new StreamWriter(sw)) {
            w.writeHeader("id", "name", "score");
            for (Map<String, Object> r : rows()) w.writeRow(r);
            assertThat(w.rowCount()).isEqualTo(5);
        }
        assertThat(JDogo.decode(sw.toString())).isEqualTo(rows());
    }

    @Test
    void readerReadsRowsFromTextAndBytes() throws Exception {
        String text = JDogo.encode(rows());
        List<Map<String, Object>> got = new ArrayList<>();
        try (StreamReader r = new StreamReader(new StringReader(text))) {
            for (Map<String, Object> row : r) got.add(row);
        }
        assertThat(got).isEqualTo(rows());
        try (StreamReader r = new StreamReader(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))) {
            assertThat(r.stream().count()).isEqualTo(5);
        }
    }

    @Test
    void readerErrorsAreJDogoExceptions() {
        assertThatThrownBy(() -> new StreamReader(new StringReader("not a table")).hasNext())
                .isInstanceOf(JDogoDeserializationException.class);
        String text = JDogo.encode(rows());
        assertThatThrownBy(() -> new StreamReader(new StringReader(text), 64, 2).forEachRemaining(r -> {}))
                .isInstanceOf(SecurityLimitExceededException.class);
    }

    @Test
    void visitorSeesHeaderRowsAndCells() {
        List<String> events = new ArrayList<>();
        Streams.parse(JDogo.encode(rows()), new Visitor() {
            @Override public void onHeader(List<String> names) { events.add("header " + names); }
            @Override public void onRowEnd(long i) { events.add("row " + i); }
        });
        assertThat(events).first().isEqualTo("header [id, name, score]");
        assertThat(events).hasSize(6).last().isEqualTo("row 4");
    }

    @Test
    void columnarReadsTypedColumns() throws Exception {
        String text = JDogo.encode(rows());
        ColumnarBatch b = Streams.columnar(text);
        assertThat(b.rowCount()).isEqualTo(5);
        assertThat(b.columnNames()).containsExactly("id", "name", "score");
        assertThat(b.getInt("id", 3)).isEqualTo(3);
        assertThat(b.getString("name", 2)).isEqualTo("n2");
        assertThat(b.toRowMaps()).isEqualTo(rows());
        ColumnarBatch fromBytes = Streams.columnar(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        assertThat(fromBytes.getDouble("score", 4)).isEqualTo(4.25);
    }
}
