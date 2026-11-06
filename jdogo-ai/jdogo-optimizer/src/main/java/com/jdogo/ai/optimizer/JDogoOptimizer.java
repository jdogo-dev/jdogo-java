package com.jdogo.ai.optimizer;

import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.ai.tokenizer.ModelTokenizer;
import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.api.OptimizationStrategy;
import com.jdogo.core.mapper.JDogoCoreMapper;

import java.nio.charset.StandardCharsets;
import java.util.*;

public class JDogoOptimizer {

    private final Set<FormatMode> allowedFormats;
    private final OptimizationStrategy strategy;
    private final EncodingType encoding;
    private final boolean strictLossless;
    private final int tokenBudget;

    private final Map<FormatMode, JDogoMapper> mappers = new HashMap<>();

    public JDogoOptimizer(Builder builder) {
        this.allowedFormats = Collections.unmodifiableSet(new HashSet<>(builder.formats));
        this.strategy = builder.strategy;
        this.encoding = builder.encoding;
        this.strictLossless = builder.strictLossless;
        this.tokenBudget = builder.tokenBudget;

        for (FormatMode mode : allowedFormats) {
            mappers.put(mode, JDogoCoreMapper.create(JDogoConfig.builder().formatMode(mode).build()));
        }
        if (!mappers.containsKey(FormatMode.JSON)) {
            mappers.put(FormatMode.JSON, JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.JSON).build()));
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public OptimizedPayload optimize(Object input) {
        if (input == null) {
            return OptimizedPayload.builder()
                    .content("null")
                    .format(FormatMode.JSON)
                    .tokenCount(1)
                    .baselineTokenCount(1)
                    .byteSize(4)
                    .baselineByteSize(4)
                    .tokenReductionPercent(0.0)
                    .byteReductionPercent(0.0)
                    .explanation("Input is null")
                    .build();
        }

        // 1. Baseline JSON
        JDogoMapper jsonMapper = mappers.get(FormatMode.JSON);
        String jsonPayload = jsonMapper.encode(input);
        int baseTokens = ModelTokenizer.countTokens(jsonPayload, encoding);
        int baseBytes = jsonPayload.getBytes(StandardCharsets.UTF_8).length;

        // 2. Evaluate candidate formats
        List<Candidate> candidates = new ArrayList<>();
        for (FormatMode mode : allowedFormats) {
            try {
                JDogoMapper mapper = mappers.get(mode);
                if (mapper == null) {
                    mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(mode).build());
                    mappers.put(mode, mapper);
                }

                long start = System.nanoTime();
                String payload = mapper.encode(input);
                long latencyNs = System.nanoTime() - start;

                int tokens = ModelTokenizer.countTokens(payload, encoding);
                int bytes = payload.getBytes(StandardCharsets.UTF_8).length;

                candidates.add(new Candidate(mode, payload, tokens, bytes, latencyNs));
            } catch (Exception ignored) {
                // If candidate encoding fails, candidate is omitted
            }
        }

        if (candidates.isEmpty()) {
            return fallbackJson(jsonPayload, baseTokens, baseBytes, "All candidates failed; falling back to JSON");
        }

        // 3. Selection based on strategy
        Candidate winner = selectWinner(candidates);

        // Budget check
        if (tokenBudget > 0 && winner.tokens > tokenBudget) {
            // Find one within budget or smallest
            candidates.sort(Comparator.comparingInt(c -> c.tokens));
            winner = candidates.get(0);
        }

        double tokenReduction = baseTokens > 0 ? ((baseTokens - winner.tokens) / (double) baseTokens) * 100.0 : 0.0;
        double byteReduction = baseBytes > 0 ? ((baseBytes - winner.bytes) / (double) baseBytes) * 100.0 : 0.0;

        String explanation = String.format(Locale.US,
                "Selected %s using strategy %s: tokens %d vs JSON %d (%+.1f%%), bytes %d vs JSON %d (%+.1f%%)",
                winner.mode, strategy, winner.tokens, baseTokens, -tokenReduction, winner.bytes, baseBytes, -byteReduction);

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
                .build();
    }

    private Candidate selectWinner(List<Candidate> candidates) {
        return switch (strategy) {
            case MINIMUM_TOKENS -> candidates.stream().min(Comparator.comparingInt(c -> c.tokens)).orElse(candidates.get(0));
            case MINIMUM_BYTES -> candidates.stream().min(Comparator.comparingInt(c -> c.bytes)).orElse(candidates.get(0));
            case LOWEST_LATENCY -> candidates.stream().min(Comparator.comparingLong(c -> c.latencyNs)).orElse(candidates.get(0));
            case MAXIMUM_COMPATIBILITY -> candidates.stream().filter(c -> c.mode == FormatMode.JSON).findFirst().orElse(candidates.get(0));
            case LOSSLESS_ONLY, BALANCED -> {
                // Balanced: minimize tokens with slight bias toward Compact or Typed
                yield candidates.stream().min(Comparator.comparingInt((Candidate c) -> c.tokens).thenComparingInt(c -> c.bytes)).orElse(candidates.get(0));
            }
        };
    }

    private OptimizedPayload fallbackJson(String json, int tokens, int bytes, String reason) {
        return OptimizedPayload.builder()
                .content(json)
                .format(FormatMode.JSON)
                .tokenCount(tokens)
                .baselineTokenCount(tokens)
                .byteSize(bytes)
                .baselineByteSize(bytes)
                .tokenReductionPercent(0.0)
                .byteReductionPercent(0.0)
                .explanation(reason)
                .build();
    }

    private record Candidate(FormatMode mode, String payload, int tokens, int bytes, long latencyNs) {}

    public static final class Builder {
        private final Set<FormatMode> formats = new LinkedHashSet<>();
        private OptimizationStrategy strategy = OptimizationStrategy.MINIMUM_TOKENS;
        private EncodingType encoding = EncodingType.O200K_BASE;
        private boolean strictLossless = true;
        private int tokenBudget = -1;

        public Builder() {
            formats.add(FormatMode.COMPACT);
            formats.add(FormatMode.TOON);
            formats.add(FormatMode.JSON);
        }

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
