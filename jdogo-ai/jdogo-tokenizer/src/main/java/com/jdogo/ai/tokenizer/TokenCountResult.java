package com.jdogo.ai.tokenizer;

public record TokenCountResult(
        int tokenCount,
        MeasurementMethod method,
        String encodingName
) {
    public static TokenCountResult exact(int count, String encoding) {
        return new TokenCountResult(count, MeasurementMethod.EXACT_BPE, encoding);
    }

    public static TokenCountResult estimate(int count, String encoding) {
        return new TokenCountResult(count, MeasurementMethod.PROVIDER_ESTIMATE, encoding);
    }

    public static TokenCountResult heuristic(int count) {
        return new TokenCountResult(count, MeasurementMethod.HEURISTIC, "heuristic-regex");
    }
}
