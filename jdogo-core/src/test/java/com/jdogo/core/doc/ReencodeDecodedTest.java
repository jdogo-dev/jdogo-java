package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A service that decodes JDogo and encodes it again must write the same document. Decoded rows
 * share one schema object even when they have different fields, so the encoder may read a decoded
 * row by schema index only when the row has every field.
 */
class ReencodeDecodedTest {

    private static void assertStable(String json) {
        Object value = DocCodec.decode(json);
        String once = DocCodec.encode(value);
        Object decoded = DocCodec.decode(once);
        assertThat(decoded).isEqualTo(value);
        assertThat(DocCodec.encode(decoded)).as("re-encoding %s", json).isEqualTo(once);
    }

    @Test
    void sparseRowsKeepEveryColumn() {
        assertStable("[{\"a\":1},{\"b\":2}]");
        assertStable("[{\"b\":\"x\\ny\"},{\"a\":2}]");
        assertStable("[{\"a\":1},{\"b\":\"x\\ny\"},{\"a\":[1,[2,{}]]}]");
        assertStable("[{\"a\":1,\"b\":2},{\"a\":3},{\"b\":4},{}]");
        assertStable("[{\"a\":null},{\"b\":null},{\"a\":1,\"b\":null}]");
    }

    @Test
    void sparseRowsWithOneFieldEachAreNotTreatedAsUniform() {
        // Every row has one key, so all sizes match: the old check took that as a uniform table.
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 200; i++) {
            if (i > 0) sb.append(',');
            sb.append(i % 2 == 0 ? "{\"a\":" + i + "}" : "{\"b\":\"v" + i + "\"}");
        }
        assertStable(sb.append(']').toString());
    }

    @Test
    void longFullTablesStillRoundTripThroughTheCache() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 300; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"id\":\"ORD-").append(1000 + i).append("\",\"qty\":").append(i % 7)
                    .append(",\"note\":\"n").append(i % 13).append("\"}");
        }
        String json = sb.append(']').toString();
        assertStable(json);
        assertStable(json); // second time through the memoized schema
    }

    @Test
    @SuppressWarnings("unchecked")
    void editedDecodedRowsAreWrittenAsEdited() {
        List<Map<String, Object>> rows = (List<Map<String, Object>>) DocCodec.decode(
                DocCodec.encode(DocCodec.decode("[{\"a\":1,\"b\":2},{\"a\":3,\"b\":4},{\"a\":5,\"b\":6}]")));
        rows.get(1).remove("b");
        rows.get(2).put("c", 7);
        List<Map<String, Object>> expected = List.of(
                new LinkedHashMap<>(Map.of("a", 1, "b", 2)),
                new LinkedHashMap<>(Map.of("a", 3)),
                new LinkedHashMap<>(Map.of("a", 5)));
        expected.get(0).clear();
        expected.get(0).put("a", 1);
        expected.get(0).put("b", 2);
        expected.get(2).put("b", 6);
        expected.get(2).put("c", 7);
        String fromDecoded = DocCodec.encode(rows);
        assertThat(DocCodec.decode(fromDecoded)).isEqualTo(expected);
        assertThat(fromDecoded).isEqualTo(DocCodec.encode(expected));
    }
}
