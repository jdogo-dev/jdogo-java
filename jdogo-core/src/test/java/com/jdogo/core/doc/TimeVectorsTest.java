package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Spec 2.2 time columns, shared with Python and TypeScript (time_vectors.json). */
class TimeVectorsTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> vectors() throws Exception {
        return (Map<String, Object>) DocCodec.decode(Files.readString(Path.of("../spec/fixtures/time_vectors.json")));
    }

    @Test
    void encode() throws Exception {
        for (Object o : (List<?>) vectors().get("encode")) {
            Map<?, ?> c = (Map<?, ?>) o;
            boolean time = Boolean.TRUE.equals(((Map<?, ?>) c.get("options")).get("time_deltas"));
            assertThat(DocCodec.encode(c.get("value"), new DocCodec.EncodeOptions(time))).as((String) c.get("name")).isEqualTo(c.get("expected"));
            assertThat(DocCodec.decode((String) c.get("expected"))).as((String) c.get("name")).isEqualTo(c.get("value"));
        }
    }

    @Test
    void decode() throws Exception {
        for (Object o : (List<?>) vectors().get("decode")) {
            Map<?, ?> c = (Map<?, ?>) o;
            assertThat(DocCodec.decode((String) c.get("text"))).as((String) c.get("name")).isEqualTo(c.get("expected"));
        }
    }

    @Test
    void invalid() throws Exception {
        for (Object o : (List<?>) vectors().get("invalid")) {
            Map<?, ?> c = (Map<?, ?>) o;
            var thrown = assertThatThrownBy(() -> DocCodec.decode((String) c.get("text"))).as((String) c.get("name")).isInstanceOf(RuntimeException.class);
            if (c.get("error") != null) thrown.hasMessageContaining((String) c.get("error"));
        }
    }
}
