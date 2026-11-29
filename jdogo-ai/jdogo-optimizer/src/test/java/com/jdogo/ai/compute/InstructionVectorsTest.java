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

    @Test
    @SuppressWarnings("unchecked")
    void routingInstructionMatchesTheSpec() throws Exception {
        Map<String, Object> file = (Map<String, Object>) DocCodec.decode(
                Files.readString(Path.of("../../spec/fixtures/instruction_vectors.json")));
        List<Map<String, Object>> cases = (List<Map<String, Object>>) file.get("cases");
        Map<String, Object> routing = cases.stream()
                .filter(c -> "COMPUTE_ROUTING_INSTRUCTION".equals(c.get("constant"))).findFirst().orElseThrow();
        assertThat(JDogoCompute.COMPUTE_ROUTING_INSTRUCTION).isEqualTo(routing.get("text"));
    }
}
