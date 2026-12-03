package com.jdogo.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.core.doc.DocCodec;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The shared encoder vectors (spec/fixtures/conformance_encode_vectors.json), checked by the Java SDK itself:
 *  compact bytes, the prompt (legible) encoding, its dense variant and the instruction. Python and TypeScript
 *  check the same file. */
class LegibleVectorsTest {

    @Test
    @SuppressWarnings("unchecked")
    void encoderVectorsMatch() throws Exception {
        File f = new File("../spec/fixtures/conformance_encode_vectors.json");
        if (!f.exists()) f = new File("spec/fixtures/conformance_encode_vectors.json");
        List<Map<String, Object>> vectors = new ObjectMapper().readValue(f, List.class);
        assertThat(vectors).hasSizeGreaterThanOrEqualTo(200);
        int variants = 0;
        for (Map<String, Object> vec : vectors) {
            Object data = vec.get("data");
            assertThat(DocCodec.encode(data)).as(vec.get("id") + ": compact").isEqualTo(vec.get("compact"));
            for (Map<String, Object> v : (List<Map<String, Object>>) vec.get("variants")) {
                String q = (String) v.get("question");
                String id = vec.get("id") + (q == null ? "" : " / " + q);
                String keys = DocCodec.encodeLegibleKeys(data, q);
                assertThat(keys).as(id + ": legible").isEqualTo(v.get("legible_keys"));
                assertThat(DocCodec.encodeLegibleKeysDense(data, q)).as(id + ": dense").isEqualTo(v.get("dense"));
                assertThat(JDogoAI.instructionFor(keys)).as(id + ": instruction").isEqualTo(v.get("instruction"));
                variants++;
            }
        }
        assertThat(variants).isGreaterThanOrEqualTo(240);
    }
}
