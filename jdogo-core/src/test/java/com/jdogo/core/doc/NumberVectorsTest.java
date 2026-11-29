package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Number edge cases shared with Python and TypeScript (number_vectors.json at the repository root). */
class NumberVectorsTest {

    @SuppressWarnings("unchecked")
    private static Object special(Object v) {
        if (v instanceof Map<?, ?> m && m.size() == 1 && m.containsKey("$num")) {
            return switch ((String) m.get("$num")) {
                case "NaN" -> Double.NaN;
                case "Infinity" -> Double.POSITIVE_INFINITY;
                default -> Double.NEGATIVE_INFINITY;
            };
        }
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            m.forEach((k, x) -> out.put((String) k, special(x)));
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object x : l) out.add(special(x));
            return out;
        }
        return v;
    }

    @Test
    @SuppressWarnings("unchecked")
    void sharedNumberVectors() throws Exception {
        Map<String, Object> v = (Map<String, Object>) DocCodec.decode(Files.readString(Path.of("../spec/fixtures/number_vectors.json")));
        for (Map<String, Object> c : (List<Map<String, Object>>) v.get("encode")) {
            assertThat(DocCodec.encode(special(c.get("value")))).as((String) c.get("name")).isEqualTo(c.get("expected"));
        }
        for (Map<String, Object> c : (List<Map<String, Object>>) v.get("decode")) {
            String name = (String) c.get("name"), text = (String) c.get("text");
            if (c.containsKey("error")) {
                assertThatThrownBy(() -> DocCodec.decode(text)).as(name).hasMessageContaining((String) c.get("error"));
            } else if (c.containsKey("exact")) {
                assertThat(String.valueOf(DocCodec.decode(text))).as(name).isEqualTo(c.get("exact"));
            } else {
                assertThat(((Number) DocCodec.decode(text)).doubleValue()).as(name)
                        .isEqualTo(((Number) c.get("equals")).doubleValue());
            }
        }
    }
}
