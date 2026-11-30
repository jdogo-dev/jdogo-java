package com.jdogo.ai.compute;

import com.jdogo.core.doc.DocCodec;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The routing instruction is byte-identical in every SDK: each checks its own constant against the spec fixture. */
class InstructionVectorsTest {

    private static Path resolveFixture(String name) {
        Path p1 = Path.of("../spec/fixtures", name);
        if (Files.exists(p1)) return p1;
        Path p2 = Path.of("../../spec/fixtures", name);
        if (Files.exists(p2)) return p2;
        return Path.of("spec/fixtures", name);
    }

    @Test
    @SuppressWarnings("unchecked")
    void routingInstructionMatchesTheSpec() throws Exception {
        Map<String, Object> file = (Map<String, Object>) DocCodec.decode(
                Files.readString(resolveFixture("instruction_vectors.json")));
        List<Map<String, Object>> cases = (List<Map<String, Object>>) file.get("cases");
        Map<String, Object> routing = cases.stream()
                .filter(c -> "COMPUTE_ROUTING_INSTRUCTION".equals(c.get("constant"))).findFirst().orElseThrow();
        assertThat(JDogoCompute.COMPUTE_ROUTING_INSTRUCTION).isEqualTo(routing.get("text"));
    }
}
