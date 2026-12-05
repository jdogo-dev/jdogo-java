package com.jdogo.ai.optimizer;

import com.jdogo.ai.JDogoAI;
import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.ai.tokenizer.ModelTokenizer;
import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.api.OptimizationStrategy;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.mapper.JDogoCoreMapper;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Encodes a value in each allowed format, measures the tokens, and returns the cheapest one
 * together with a receipt that shows the measurements behind the choice.
 *
 * <p>For the token strategies a JDogo candidate is charged its text plus the instruction a
 * model needs to read it ({@link JDogoAI#instructionFor}), so JDogo is only chosen when it is
 * cheaper overall. With {@code strictLossless} (the default) a candidate is only offered when
 * decoding it gives back the input. The receipt has the same fields and reasons as
 * {@code jdogo.optimize} in Python and {@code optimize} in TypeScript.
 */
public class JDogoOptimizer {

    /** Reasons, identical in all three SDKs. */
    public static final String REASON_FEWEST = "fewest tokens";
    public static final String REASON_INSTRUCTION = "instruction costs more than it saves";
    public static final String REASON_JSON_SMALLER = "json has fewer tokens";
    public static final String REASON_NO_LOSSLESS = "no other format round-trips";
    /** Receipt {@code rejected[].reason}: the format's output did not decode back to the input. */
    public static final String REJECT_NOT_LOSSLESS = "does not round-trip";
    /** Receipt {@code rejected[].reason} prefix: the encoder threw; the exception class follows. */
    public static final String REJECT_ENCODE_ERROR = "encode error";

    /** Candidates are always tried and listed in this order, so ties resolve the same way everywhere. */
    private static final List<FormatMode> ORDER = List.of(FormatMode.COMPACT, FormatMode.TYPED,
            FormatMode.ADAPTIVE, FormatMode.JSON);

    private final List<FormatMode> allowedFormats;
    private final OptimizationStrategy strategy;
    private final EncodingType encoding;
    private final boolean strictLossless;
    private final int tokenBudget;

    private final Map<FormatMode, JDogoMapper> mappers = new EnumMap<>(FormatMode.class);

    public JDogoOptimizer(Builder builder) {
        List<FormatMode> formats = new ArrayList<>(builder.formats);
        formats.sort(Comparator.comparingInt(ORDER::indexOf));
        this.allowedFormats = List.copyOf(formats);
        this.strategy = builder.strategy;
        this.encoding = builder.encoding;
        this.strictLossless = builder.strictLossless;
        this.tokenBudget = builder.tokenBudget;

        for (FormatMode mode : allowedFormats) {
            mappers.put(mode, JDogoCoreMapper.create(JDogoConfig.builder().formatMode(mode).build()));
        }
        mappers.computeIfAbsent(FormatMode.JSON, m -> JDogoCoreMapper.create(JDogoConfig.builder().formatMode(m).build()));
    }

    public static JDogoOptimizer create() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    private static final List<java.util.function.Consumer<Map<String, Object>>> RECEIPT_LISTENERS =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final System.Logger LOG = System.getLogger(JDogoOptimizer.class.getName());

    /**
     * Calls {@code listener} with the receipt after every {@link #optimize(Object)}, for logging and metrics.
     * Each listener gets its own copy of the receipt. A listener that throws is logged as a warning and never
     * breaks {@code optimize}. Close the returned handle to remove the listener.
     *
     * <pre>{@code
     * AutoCloseable stop = JDogoOptimizer.onReceipt(r -> log.info("jdogo {} saved {} tokens", r.get("chosen"), r.get("savedTokens")));
     * }</pre>
     */
    public static AutoCloseable onReceipt(java.util.function.Consumer<Map<String, Object>> listener) {
        Objects.requireNonNull(listener, "listener");
        RECEIPT_LISTENERS.add(listener);
        return () -> RECEIPT_LISTENERS.remove(listener);
    }

    public OptimizedPayload optimize(Object input) {
        OptimizedPayload payload = optimizeInternal(input);
        if (!RECEIPT_LISTENERS.isEmpty()) {
            for (java.util.function.Consumer<Map<String, Object>> listener : RECEIPT_LISTENERS) {
                try {
                    listener.accept(deepCopy(payload.receipt()));
                } catch (RuntimeException e) {
                    // A monitoring hook must never break the call it observes.
                    LOG.log(System.Logger.Level.WARNING, "jdogo receipt listener threw", e);
                }
            }
        }
        return payload;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopy(Map<String, Object> m) {
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> out.put(k, copyValue(v)));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Object copyValue(Object v) {
        if (v instanceof Map<?, ?> map) return deepCopy((Map<String, Object>) map);
        if (v instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object o : list) out.add(copyValue(o));
            return out;
        }
        return v;
    }

    private OptimizedPayload optimizeInternal(Object input) {
        String tokenizerLabel = encoding.name().toLowerCase(Locale.ROOT) + " (measured)";

        // 1. Baseline JSON
        String jsonPayload = input == null ? "null" : mappers.get(FormatMode.JSON).encode(input);
        int baseTokens = ModelTokenizer.countTokens(jsonPayload, encoding);
        int baseBytes = jsonPayload.getBytes(StandardCharsets.UTF_8).length;
        String expected = strictLossless ? canonical(jsonPayload) : null;

        // 2. Encode and measure each allowed format; drop any that does not decode back to the input
        List<Candidate> candidates = new ArrayList<>();
        List<Map<String, Object>> rejected = new ArrayList<>();
        boolean dropped = false;
        for (FormatMode mode : allowedFormats) {
            try {
                long start = System.nanoTime();
                String payload = mode == FormatMode.JSON ? jsonPayload : mappers.get(mode).encode(input);
                long latencyNs = System.nanoTime() - start;
                if (mode != FormatMode.JSON && expected != null && !roundTrips(mode, payload, expected)) {
                    dropped = true;
                    rejected.add(rejection(mode, REJECT_NOT_LOSSLESS));
                    continue;
                }
                int tokens = mode == FormatMode.JSON ? baseTokens : ModelTokenizer.countTokens(payload, encoding);
                int instruction = isJdogo(mode) ? ModelTokenizer.countTokens(JDogoAI.instructionFor(payload), encoding) : 0;
                candidates.add(new Candidate(mode, payload, tokens, instruction,
                        payload.getBytes(StandardCharsets.UTF_8).length, latencyNs));
            } catch (Exception e) {
                dropped = true;
                rejected.add(rejection(mode, REJECT_ENCODE_ERROR)); // the same text in every SDK; no exception class
            }
        }
        if (candidates.isEmpty()) {
            Candidate json = new Candidate(FormatMode.JSON, jsonPayload, baseTokens, 0, baseBytes, 0);
            return build(json, List.of(json), rejected, REASON_NO_LOSSLESS, "json", baseTokens, baseBytes, tokenizerLabel,
                    "No allowed format could encode this value losslessly; falling back to JSON");
        }

        // 3. Choose
        Candidate winner = selectWinner(candidates);
        String reason = reasonFor(winner, candidates, baseTokens, dropped);
        if (tokenBudget > 0 && winner.total() > tokenBudget) {
            winner = candidates.stream().min(Comparator.comparingInt(Candidate::total)).orElseThrow();
            reason = "token budget";
        }
        boolean fellBack = winner.mode == FormatMode.JSON && dropped && candidates.size() == 1;

        String explanation = String.format(Locale.US,
                "Selected %s using strategy %s: %d tokens + %d instruction vs JSON %d; %d bytes vs JSON %d",
                winner.mode, strategy, winner.tokens, winner.instruction, baseTokens, winner.bytes, baseBytes);
        return build(winner, candidates, rejected, reason, fellBack ? "json" : null, baseTokens, baseBytes, tokenizerLabel, explanation);
    }

    private static Map<String, Object> rejection(FormatMode mode, String why) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("format", name(mode));
        m.put("reason", why);
        return m;
    }

    private OptimizedPayload build(Candidate winner, List<Candidate> candidates, List<Map<String, Object>> rejected,
                                   String reason, String fallback,
                                   int baseTokens, int baseBytes, String tokenizerLabel, String explanation) {
        List<Map<String, Object>> candidateList = new ArrayList<>();
        int instructionTokens = 0;
        for (Candidate c : candidates) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("format", name(c.mode));
            m.put("tokens", c.tokens);
            candidateList.add(m);
            if (isJdogo(c.mode) && (instructionTokens == 0 || c == winner)) instructionTokens = c.instruction;
        }
        int saved = winner.mode == FormatMode.JSON ? 0 : baseTokens - winner.total();

        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("chosen", name(winner.mode));
        receipt.put("reason", reason);
        receipt.put("tokenizer", tokenizerLabel);
        receipt.put("candidates", candidateList);
        receipt.put("instructionTokens", instructionTokens);
        receipt.put("savedTokens", saved);
        receipt.put("savedPercent", round1(baseTokens > 0 ? saved * 100.0 / baseTokens : 0.0));
        receipt.put("fallback", fallback);
        receipt.put("encodeMs", Math.round(winner.latencyNs / 10_000.0) / 100.0);
        // Formats that were tried and dropped, each with the reason
        receipt.put("rejected", List.copyOf(rejected));
        if (tokenBudget > 0) {
            // The budget is best effort: the smallest lossless candidate is chosen, and it can still be over.
            receipt.put("budgetTokens", tokenBudget);
            receipt.put("overBudget", winner.total() > tokenBudget);
        }

        double tokenReduction = baseTokens > 0 ? ((baseTokens - winner.tokens) / (double) baseTokens) * 100.0 : 0.0;
        double byteReduction = baseBytes > 0 ? ((baseBytes - winner.bytes) / (double) baseBytes) * 100.0 : 0.0;
        return OptimizedPayload.builder()
                .content(winner.payload)
                .format(winner.mode)
                .tokenCount(winner.tokens)
                .baselineTokenCount(baseTokens)
                .byteSize(winner.bytes)
                .baselineByteSize(baseBytes)
                .tokenReductionPercent(tokenReduction)
                .byteReductionPercent(byteReduction)
                .explanation(explanation)
                .receipt(Collections.unmodifiableMap(receipt))
                .build();
    }

    private Candidate selectWinner(List<Candidate> candidates) {
        return switch (strategy) {
            case MINIMUM_BYTES -> min(candidates, Comparator.comparingInt(Candidate::bytes));
            case LOWEST_LATENCY -> min(candidates, Comparator.comparingLong(Candidate::latencyNs));
            case MAXIMUM_COMPATIBILITY -> candidates.stream().filter(c -> c.mode == FormatMode.JSON).findFirst()
                    .orElse(candidates.get(0));
            case MINIMUM_TOKENS, LOSSLESS_ONLY, BALANCED ->
                    min(candidates, Comparator.comparingInt(Candidate::total).thenComparingInt(Candidate::bytes));
        };
    }

    private String reasonFor(Candidate winner, List<Candidate> candidates, int baseTokens, boolean dropped) {
        switch (strategy) {
            case MINIMUM_BYTES: return "fewest bytes";
            case LOWEST_LATENCY: return "fastest encode";
            case MAXIMUM_COMPATIBILITY: return "most compatible";
            default: break;
        }
        if (winner.mode != FormatMode.JSON) return REASON_FEWEST;
        Optional<Candidate> best = candidates.stream().filter(c -> c.mode != FormatMode.JSON)
                .min(Comparator.comparingInt(Candidate::total));
        if (best.isEmpty()) return dropped ? REASON_NO_LOSSLESS : REASON_JSON_SMALLER;
        return best.get().tokens < baseTokens ? REASON_INSTRUCTION : REASON_JSON_SMALLER;
    }

    /** The JSON value in the canonical JDogo form, used to check that a candidate decodes back to the input. */
    private static String canonical(String json) {
        try {
            return DocCodec.encode(DocCodec.decode(json));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private boolean roundTrips(FormatMode mode, String payload, String expected) {
        try {
            return expected.equals(DocCodec.encode(mappers.get(mode).decode(payload, Object.class)));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean isJdogo(FormatMode mode) {
        return mode == FormatMode.COMPACT || mode == FormatMode.TYPED || mode == FormatMode.ADAPTIVE;
    }

    private static String name(FormatMode mode) {
        return switch (mode) {
            case COMPACT, ADAPTIVE -> "jdogo";
            case TYPED -> "jdogo-typed";
            case JSON -> "json";
        };
    }

    private static Candidate min(List<Candidate> candidates, Comparator<Candidate> by) {
        return candidates.stream().min(by).orElse(candidates.get(0));
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private record Candidate(FormatMode mode, String payload, int tokens, int instruction, int bytes, long latencyNs) {
        int total() {
            return tokens + instruction;
        }
    }

    public static final class Builder {
        private final Set<FormatMode> formats = new LinkedHashSet<>(List.of(FormatMode.COMPACT, FormatMode.JSON));
        private OptimizationStrategy strategy = OptimizationStrategy.MINIMUM_TOKENS;
        private EncodingType encoding = EncodingType.O200K_BASE;
        private boolean strictLossless = true;
        private int tokenBudget = -1;

        /** Formats to try. The default is JDogo and JSON. */
        public Builder formats(FormatMode... modes) {
            this.formats.clear();
            this.formats.addAll(Arrays.asList(modes));
            return this;
        }

        public Builder strategy(OptimizationStrategy strategy) {
            this.strategy = strategy;
            return this;
        }

        public Builder encoding(EncodingType encoding) {
            this.encoding = encoding;
            return this;
        }

        /** When true (the default), a format is only offered if decoding it gives back the input. */
        public Builder strictLossless(boolean strictLossless) {
            this.strictLossless = strictLossless;
            return this;
        }

        public Builder tokenBudget(int tokenBudget) {
            this.tokenBudget = tokenBudget;
            return this;
        }

        public JDogoOptimizer build() {
            return new JDogoOptimizer(this);
        }
    }
}
