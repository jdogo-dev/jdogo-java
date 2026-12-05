package com.jdogo;

import com.jdogo.api.exception.JDogoDeserializationException;
import com.jdogo.api.exception.JDogoException;
import com.jdogo.api.exception.SecurityLimitExceededException;
import com.jdogo.core.doc.DocCodec;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The shared 3.0 API vectors (spec fixtures/api_vectors.json): the same encode and decode results in every SDK. */
class ApiVectorsTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> vectors() throws Exception {
        // JSON is valid JDogo, so the fixture is read with the codec, as the other vector tests do.
        return (Map<String, Object>) DocCodec.decode(Files.readString(Path.of("../spec/fixtures/api_vectors.json")));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> section(String name) throws Exception {
        List<Map<String, Object>> cases = (List<Map<String, Object>>) vectors().get(name);
        assertThat(cases).as(name).isNotEmpty();
        return cases;
    }

    private static JDogo.EncodeOptions options(Map<String, Object> c) {
        return new JDogo.EncodeOptions(JDogo.Mode.valueOf(((String) c.get("mode")).toUpperCase(Locale.ROOT)),
                Boolean.TRUE.equals(c.get("timeDeltas")));
    }

    private static Object valueOf(Map<String, Object> c) {
        if (!c.containsKey("nest")) return c.get("value");
        Object v = 1;
        for (int i = 0; i < ((Number) c.get("nest")).intValue(); i++) v = List.of(v);
        return v;
    }

    private static Class<? extends Throwable> errorClass(String error) {
        return switch (error) {
            case "decode" -> JDogoDeserializationException.class;
            case "limit" -> SecurityLimitExceededException.class;
            case "argument" -> IllegalArgumentException.class;
            default -> throw new IllegalStateException("unknown error kind " + error);
        };
    }

    /** equals() plus the printed form, which also compares key order and 1 against 1.0. */
    private static void assertSame(Object got, Object expected, String name) {
        assertThat(got).as(name).isEqualTo(expected);
        assertThat(String.valueOf(got)).as(name).isEqualTo(String.valueOf(expected));
    }

    @Test
    void encode() throws Exception {
        for (Map<String, Object> c : section("encode")) {
            String name = (String) c.get("name");
            String got = JDogo.encode(c.get("value"), options(c));
            assertThat(got).as(name).isEqualTo(c.get("expected"));
            assertSame(JDogo.decode(got), c.get("value"), name + ": decode");
        }
    }

    @Test
    void encodeErrors() throws Exception {
        for (Map<String, Object> c : section("encodeErrors")) {
            // An unknown mode is an invalid argument in Java too: Mode.valueOf refuses it with IllegalArgumentException.
            assertThatThrownBy(() -> JDogo.encode(valueOf(c), options(c))).as((String) c.get("name"))
                    .isInstanceOf(errorClass((String) c.get("error")));
        }
    }

    @Test
    void decode() throws Exception {
        for (Map<String, Object> c : section("decode")) {
            assertSame(JDogo.decode((String) c.get("text")), c.get("expected"), (String) c.get("name"));
        }
    }

    @Test
    void decodeErrors() throws Exception {
        for (Map<String, Object> c : section("decodeErrors")) {
            assertThatThrownBy(() -> JDogo.decode((String) c.get("text"))).as((String) c.get("name"))
                    .isInstanceOf(errorClass((String) c.get("error")))
                    .isInstanceOf(JDogoException.class);
        }
    }
}
