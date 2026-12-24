package com.jdogo.ai.compute;

import com.jdogo.core.doc.DocCodec;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Every case in spec/fixtures/compute_vectors.json, run by the Java SDK itself (Python and TypeScript run the same file). */
class ComputeVectorsTest {

    private static Path fixture(String name) {
        for (String dir : List.of("../spec/fixtures", "../../spec/fixtures", "spec/fixtures")) {
            Path p = Path.of(dir, name);
            if (Files.exists(p)) return p;
        }
        throw new IllegalStateException("spec fixture not found: " + name);
    }

    @Test
    @SuppressWarnings("unchecked")
    void allComputeVectors() throws Exception {
        List<Map<String, Object>> vectors = (List<Map<String, Object>>) DocCodec.decode(Files.readString(fixture("compute_vectors.json")));
        int n = 0;
        for (Map<String, Object> v : vectors) {
            String name = (String) v.get("name");
            switch ((String) v.get("type")) {
                case "eval" -> {
                    Map<String, Object> exp = (Map<String, Object>) v.get("expected");
                    JDogoCompute.ComputeResult res = JDogoCompute.runCompute((String) v.get("expression"), v.get("data"),
                            Boolean.TRUE.equals(v.get("with_refs")));
                    assertThat(res.ok()).as("ok on " + name).isEqualTo(exp.get("ok"));
                    if (Boolean.TRUE.equals(exp.get("ok"))) {
                        Object want = exp.get("value");
                        if (exp.get("exact_value") != null) {
                            // the result must equal these decimal digits exactly (a Double, or digits in a String)
                            Object got = res.value();
                            java.math.BigDecimal gotDec = got instanceof Double d ? new java.math.BigDecimal(Double.toString(d)) : new java.math.BigDecimal(String.valueOf(got));
                            assertThat(gotDec.compareTo(new java.math.BigDecimal((String) exp.get("exact_value")))).as(name + " exact value, got " + got).isZero();
                        } else if (want == null) assertThat(res.value()).as(name).isNull();
                        else if (want instanceof Number w) assertThat(((Number) res.value()).doubleValue()).as(name).isCloseTo(w.doubleValue(), within(1e-4));
                        else if (!(want instanceof List) && !(want instanceof Map)) assertThat(res.value()).as(name).isEqualTo(want);
                    } else if (exp.get("error_contains") != null) {
                        assertThat(res.error().toLowerCase()).as(name).contains(((String) exp.get("error_contains")).toLowerCase());
                    }
                }
                case "check" -> assertThat(JDogoCompute.verifyResult((String) v.get("expression"), v.get("data"), v.get("value")))
                        .as(name).startsWith((String) ((Map<String, Object>) v.get("expected")).get("check_status"));
                case "schema_card" -> assertThat(JDogoCompute.generateSchemaCard(v.get("data"))).as(name).isEqualTo(v.get("expected_card"));
                case "parse_answer" -> assertThat(JDogoCompute.parseComputeAnswer((String) v.get("text"))).as(name).isEqualTo(v.get("expected_expression"));
                case "compute_question" -> assertThat(JDogoCompute.questionForCompute((String) v.get("question"))).as(name).isEqualTo(v.get("expected_question"));
                default -> { continue; }
            }
            n++;
        }
        assertThat(n).isGreaterThanOrEqualTo(190);
    }

    @Test
    @SuppressWarnings("unchecked")
    void bothInstructionsMatchTheSpec() throws Exception {
        Map<String, Object> file = (Map<String, Object>) DocCodec.decode(Files.readString(fixture("instruction_vectors.json")));
        for (Map<String, Object> c : (List<Map<String, Object>>) file.get("cases")) {
            String text = switch ((String) c.get("constant")) {
                case "COMPUTE_ROUTING_INSTRUCTION" -> JDogoCompute.COMPUTE_ROUTING_INSTRUCTION;
                case "COMPUTE_INSTRUCTION" -> JDogoCompute.COMPUTE_INSTRUCTION;
                case "CONTEXT_MODEL_INSTRUCTION" -> null; // checked in jdogo-context (ContextWireTest)
                default -> throw new AssertionError("unknown constant " + c.get("constant"));
            };
            if (text != null) assertThat(text).as((String) c.get("name")).isEqualTo(c.get("text"));
        }
    }
}
