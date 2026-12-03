package com.jdogo.ai;

import com.jdogo.core.doc.DocCodec;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** grounding_vectors.json: query prompts byte for byte with Python and TypeScript, including numbered rows. */
class GroundingVectorsTest {

    private static Path fixture() {
        for (String p : new String[] {"../spec/fixtures/grounding_vectors.json", "../../spec/fixtures/grounding_vectors.json",
                "spec/fixtures/grounding_vectors.json"}) {
            if (Files.exists(Path.of(p))) return Path.of(p);
        }
        throw new IllegalStateException("grounding_vectors.json not found");
    }

    private static OptimizationOptions options(Map<String, Object> o) {
        OptimizationOptions.Builder b = OptimizationOptions.builder();
        if (o == null) return b.build();
        if (Boolean.TRUE.equals(o.get("grounded"))) b.groundCounts(true);
        if (o.get("id_column") instanceof String s) b.idColumn(s);
        if (o.get("ground_max_rows") instanceof Number n) b.groundMaxRows(n.intValue());
        if (Boolean.TRUE.equals(o.get("number_rows"))) b.numberRows(true);
        return b.build();
    }

    @Test
    @SuppressWarnings("unchecked")
    void promptsMatchByteForByte() throws Exception {
        List<Map<String, Object>> vectors = (List<Map<String, Object>>) DocCodec.decode(Files.readString(fixture()));
        int checked = 0;
        for (Map<String, Object> v : vectors) {
            if (v.containsKey("answer_text")) continue;
            String q = (String) v.get("question");
            OptimizationOptions opts = options((Map<String, Object>) v.get("options"));
            if (v.containsKey("error")) {
                assertThatThrownBy(() -> JDogoAI.formatQueryPrompt(q, v.get("data"), opts))
                        .as((String) v.get("name")).isInstanceOf(IllegalArgumentException.class);
            } else {
                assertThat(JDogoAI.formatQueryPrompt(q, v.get("data"), opts)).as((String) v.get("name")).isEqualTo(v.get("prompt"));
            }
            checked++;
        }
        assertThat(checked).isGreaterThan(10);
    }
}
