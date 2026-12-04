package com.jdogo.format.compact;

import com.jdogo.api.JDogoMapper;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.mapper.JDogoCoreMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The default reader (the mapper) on the shared edge cases (read_edge_cases.json): 1.x text, escapes, every
 * document kind, CRLF line endings and malformed input. Every SDK reads them to the same values.
 */
class ReadEdgeCasesTest {

    private static Path resolveFixture(String name) {
        Path p1 = Path.of("../spec/fixtures", name);
        if (Files.exists(p1)) return p1;
        Path p2 = Path.of("../../spec/fixtures", name);
        if (Files.exists(p2)) return p2;
        return Path.of("spec/fixtures", name);
    }

    /** The same JSON value: numbers by value (5 and 5.0, spec 2.1 rule 5.2), object keys in order. */
    private static boolean same(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) {
            return new BigDecimal(x.toString()).compareTo(new BigDecimal(y.toString())) == 0;
        }
        if (a instanceof Map<?, ?> m && b instanceof Map<?, ?> n) {
            if (!new ArrayList<>(m.keySet()).equals(new ArrayList<>(n.keySet()))) return false;
            for (Object k : m.keySet()) if (!same(m.get(k), n.get(k))) return false;
            return true;
        }
        if (a instanceof List<?> l && b instanceof List<?> k) {
            if (l.size() != k.size()) return false;
            for (int i = 0; i < l.size(); i++) if (!same(l.get(i), k.get(i))) return false;
            return true;
        }
        return Objects.equals(a, b);
    }

    @Test
    @SuppressWarnings("unchecked")
    void sharedReadEdgeCases() throws Exception {
        JDogoMapper mapper = JDogoCoreMapper.create();
        // The file nests one case 64 levels deep inside its own structure, so it is read with a higher limit.
        Map<String, Object> v = (Map<String, Object>) DocCodec.decode(Files.readString(resolveFixture("read_edge_cases.json")), 100, 100_000);
        List<Map<String, Object>> cases = (List<Map<String, Object>>) v.get("cases");
        assertThat(cases).hasSizeGreaterThanOrEqualTo(60);
        for (Map<String, Object> c : cases) {
            String name = (String) c.get("name"), text = (String) c.get("text");
            if (Boolean.TRUE.equals(c.get("error"))) {
                assertThatThrownBy(() -> mapper.decode(text, Object.class)).as(name).isInstanceOf(RuntimeException.class);
            } else {
                Object got = mapper.decode(text, Object.class);
                assertThat(same(c.get("expected"), got)).as(name + ": got " + got).isTrue();
            }
        }
    }
}
