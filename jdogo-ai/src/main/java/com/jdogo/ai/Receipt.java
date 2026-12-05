package com.jdogo.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What {@link JDogoAI#optimize(Object)} reports. The fields, names and reasons are the same in every JDogo SDK
 * (spec {@code fixtures/optimizer_receipt_vectors.json}).
 *
 * @param chosen            {@code "jdogo"}, {@code "jdogo-typed"} or {@code "json"}
 * @param reason            why: {@code "fewest tokens"}, {@code "instruction costs more than it saves"},
 *                          {@code "json has fewer tokens"} or {@code "no other format round-trips"}
 * @param tokenizer         the tokenizer that counted, or that the counts are estimated
 * @param candidates        every format that was measured, with its tokens
 * @param instructionTokens tokens of the instruction a model needs to read the chosen JDogo text
 * @param savedTokens       tokens saved against compact JSON, instruction included
 * @param savedPercent      the same as a percentage of the JSON tokens
 * @param fallback          {@code "json"} when JDogo did not round-trip, else {@code null}
 * @param encodeMs          time to encode the chosen text
 * @param rejected          formats that were not offered, each with the reason
 * @param budgetTokens      the token budget, when one was set, else {@code null}
 * @param overBudget        whether the chosen text is over that budget, when one was set, else {@code null}
 */
public record Receipt(
        String chosen,
        String reason,
        String tokenizer,
        List<Candidate> candidates,
        int instructionTokens,
        int savedTokens,
        double savedPercent,
        String fallback,
        double encodeMs,
        List<Rejected> rejected,
        Integer budgetTokens,
        Boolean overBudget
) {
    /** One measured format. */
    public record Candidate(String format, int tokens) {}

    /** A format that was not offered, and why. */
    public record Rejected(String format, String reason) {}

    public Receipt {
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        rejected = rejected == null ? List.of() : List.copyOf(rejected);
    }

    /** The receipt as the map the shared vectors describe, for logging and JSON. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("chosen", chosen);
        m.put("reason", reason);
        m.put("tokenizer", tokenizer);
        List<Map<String, Object>> c = new ArrayList<>();
        for (Candidate x : candidates) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("format", x.format());
            e.put("tokens", x.tokens());
            c.add(e);
        }
        m.put("candidates", c);
        m.put("instructionTokens", instructionTokens);
        m.put("savedTokens", savedTokens);
        m.put("savedPercent", savedPercent);
        m.put("fallback", fallback);
        m.put("encodeMs", encodeMs);
        List<Map<String, Object>> r = new ArrayList<>();
        for (Rejected x : rejected) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("format", x.format());
            e.put("reason", x.reason());
            r.add(e);
        }
        m.put("rejected", r);
        if (budgetTokens != null) {
            m.put("budgetTokens", budgetTokens);
            m.put("overBudget", overBudget);
        }
        return m;
    }

    /** Reads the map form ({@link #toMap()}). */
    public static Receipt fromMap(Map<String, ?> m) {
        List<Candidate> c = new ArrayList<>();
        if (m.get("candidates") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> e) c.add(new Candidate(str(e.get("format")), num(e.get("tokens")).intValue()));
            }
        }
        List<Rejected> r = new ArrayList<>();
        if (m.get("rejected") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> e) r.add(new Rejected(str(e.get("format")), str(e.get("reason"))));
            }
        }
        Object budget = m.get("budgetTokens");
        Object over = m.get("overBudget");
        return new Receipt(
                str(m.get("chosen")), str(m.get("reason")), str(m.get("tokenizer")), c,
                num(m.get("instructionTokens")).intValue(), num(m.get("savedTokens")).intValue(),
                num(m.get("savedPercent")).doubleValue(), str(m.get("fallback")), num(m.get("encodeMs")).doubleValue(),
                r, budget == null ? null : num(budget).intValue(), over == null ? null : (Boolean) over);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static Number num(Object o) {
        return o instanceof Number n ? n : 0;
    }
}
