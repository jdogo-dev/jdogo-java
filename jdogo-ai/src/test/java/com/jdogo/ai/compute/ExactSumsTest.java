package com.jdogo.ai.compute;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Exact sums, and a rounded or out-of-range total never passes the check (same rules as jdogo-js 3.0.3). The shared
 *  cases are in spec/fixtures/compute_vectors.json; these need values JSON cannot hold. */
class ExactSumsTest {
    private static List<Map<String, Object>> rows(Object... values) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object v : values) out.add(Map.of("v", v));
        return out;
    }

    @Test
    void notFiniteValuesFail() {
        for (double bad : new double[] {Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN}) {
            for (String agg : new String[] {"sum", "avg", "min", "max", "median"}) {
                JDogoCompute.ComputeResult res = JDogoCompute.runCompute(agg + "(v)", rows(1.0, bad), false);
                assertThat(res.ok()).as(agg + " with " + bad).isFalse();
                assertThat(res.error()).contains("out of range");
            }
            assertThat(JDogoCompute.verifyResult("sum(v)", rows(1.0, bad), 1.0)).startsWith("not checked: value out of range");
        }
    }

    @Test
    void longsPastTwoToThe53StayExact() {
        List<Map<String, Object>> data = rows(9007199254740993L, 9007199254740993L);
        JDogoCompute.ComputeResult res = JDogoCompute.runCompute("sum(v)", data, false);
        assertThat(res.value()).isEqualTo("18014398509481986");
        assertThat(JDogoCompute.verifyResult("sum(v)", data, res.value())).isEqualTo("passed");
        assertThat(JDogoCompute.verifyResult("sum(v)", data, 1.8014398509481984E16)).startsWith("mismatch");
        assertThat(JDogoCompute.verifyResult("sum(v)", data, new BigInteger("18014398509481986"))).isEqualTo("passed");
    }

    @Test
    void totalsADoubleHoldsStayDoubles() {
        assertThat(JDogoCompute.runCompute("sum(v)", rows(1, 2, 3), false).value()).isEqualTo(6.0);
        assertThat(JDogoCompute.runCompute("sum(v)", rows(0.25, 0.5), false).value()).isEqualTo(0.75);
        assertThat(JDogoCompute.runCompute("sum(v)", rows(0.1, 0.2), false).value()).isEqualTo(0.3);
        assertThat(JDogoCompute.runCompute("sum(v)", rows(), false).value()).isEqualTo(0.0);
    }

    @Test
    void groupByRanksExactTotals() {
        List<Map<String, Object>> data = List.of(
                Map.of("team", "A", "v", 100000000000000L), Map.of("team", "A", "v", 0.001),
                Map.of("team", "A", "v", -100000000000000L), Map.of("team", "B", "v", 0.0005));
        assertThat(JDogoCompute.runCompute("top group by team with sum(v)", data, false).value()).isEqualTo("A");
        assertThat(JDogoCompute.runCompute("bottom group by team with sum(v)", data, false).value()).isEqualTo("B");
        assertThat(JDogoCompute.verifyResult("sum(v) where team = \"A\"", data, 0.001)).isEqualTo("passed");
        assertThat(JDogoCompute.verifyResult("sum(v) where team = \"A\"", data, 0.0)).startsWith("mismatch");
    }
}
