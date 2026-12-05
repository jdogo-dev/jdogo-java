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

/** Spec 2.3 section 7 (round_trip_vectors.json): values every SDK writes byte for byte and reads back. */
class RoundTripVectorsTest {

    private static Path resolveFixture(String name) {
        Path p1 = Path.of("../spec/fixtures", name);
        if (Files.exists(p1)) return p1;
        Path p2 = Path.of("../../spec/fixtures", name);
        if (Files.exists(p2)) return p2;
        return Path.of("spec/fixtures", name);
    }

    /** The same JSON value: numbers by value, object keys in order. */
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
    void sharedRoundTripVectors() throws Exception {
        JDogoMapper mapper = JDogoCoreMapper.create();
        Map<String, Object> v = (Map<String, Object>) DocCodec.decode(Files.readString(resolveFixture("round_trip_vectors.json")), 100, 100_000);
        for (Map<String, Object> c : (List<Map<String, Object>>) v.get("encode")) {
            String name = (String) c.get("name");
            Object value = c.get("value");
            String text = switch ((String) c.get("mode")) {
                case "compact" -> DocCodec.encode(value);
                case "readable" -> DocCodec.encodeLegibleKeys(value);
                default -> DocCodec.encodeValue(value);
            };
            assertThat(text).as(name).isEqualTo(c.get("expected"));
            Object back = mapper.decode(text, Object.class);
            assertThat(same(value, back)).as(name + ": read back as " + back).isTrue();
        }
        for (Map<String, Object> c : (List<Map<String, Object>>) v.get("decode")) {
            Object got = mapper.decode((String) c.get("text"), Object.class);
            assertThat(same(c.get("expected"), got)).as(c.get("name") + ": got " + got).isTrue();
        }
    }

    @Test
    void typedOnlyWhenTheTextStartsWithTheMarker() {
        // "@mode TYPED" inside a cell or a quoted string used to switch the mapper to the typed format.
        JDogoMapper mapper = JDogoCoreMapper.create();
        assertThat(mapper.decode("@a\nx @mode TYPED\ny", Object.class))
                .isEqualTo(DocCodec.decode("@a\nx @mode TYPED\ny"));
        assertThat(mapper.decode("\"!JDOGO/2 @mode TYPED\"", Object.class)).isEqualTo("!JDOGO/2 @mode TYPED");
        assertThat(mapper.decode("!JDOGO/2 @mode TYPED\nnull", Object.class)).isNull();
    }
}
