package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Standalone values and JSON whitespace, shared with Python and TypeScript (value_vectors.json). */
class ValueVectorsTest {

    @Test
    @SuppressWarnings("unchecked")
    void sharedValueVectors() throws Exception {
        // The file is indented JSON, so reading it is itself a whitespace test
        Map<String, Object> v = (Map<String, Object>) DocCodec.decode(Files.readString(Path.of("../spec/fixtures/value_vectors.json")));
        for (Map<String, Object> c : (List<Map<String, Object>>) v.get("standalone")) {
            String name = (String) c.get("name");
            assertThat(DocCodec.encodeValue(c.get("value"))).as(name).isEqualTo(c.get("standalone"));
            assertThat(DocCodec.decode((String) c.get("standalone"))).as(name).isEqualTo(c.get("value"));
        }
        for (Map<String, Object> c : (List<Map<String, Object>>) v.get("decode")) {
            assertThat(DocCodec.decode((String) c.get("text"))).as((String) c.get("name")).isEqualTo(c.get("expected"));
        }
    }
}
