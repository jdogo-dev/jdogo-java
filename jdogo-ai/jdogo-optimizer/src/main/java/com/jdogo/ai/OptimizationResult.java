package com.jdogo.ai;

import com.jdogo.ai.tokenizer.MeasurementMethod;
import com.jdogo.api.FormatMode;

import java.util.Map;

/**
 * Result of adaptive serialization optimization by JDogoAI.
 */
public record OptimizationResult(
        FormatMode selectedFormat,
        String encodedPayload,
        int originalBytes,
        int optimizedBytes,
        int originalTokens,
        int optimizedTokens,
        int instructionOverheadTokens,
        int netTokenSavings,
        double netTokenSavingsPercent,
        MeasurementMethod measurementMethod,
        long encodingLatencyNanos,
        String explanation,
        Map<String, CandidateMetric> candidateMetrics
) {
    public record CandidateMetric(
            String strategyName,
            int rawTokens,
            int instructionTokens,
            int totalTokens,
            int wireBytes,
            long latencyNanos
    ) {}

    public OptimizationResult(
            FormatMode selectedFormat,
            String encodedPayload,
            int originalBytes,
            int optimizedBytes,
            int originalTokens,
            int optimizedTokens,
            int instructionOverheadTokens,
            int netTokenSavings,
            double netTokenSavingsPercent,
            MeasurementMethod measurementMethod,
            long encodingLatencyNanos,
            String explanation
    ) {
        this(selectedFormat, encodedPayload, originalBytes, optimizedBytes, originalTokens, optimizedTokens,
                instructionOverheadTokens, netTokenSavings, netTokenSavingsPercent, measurementMethod,
                encodingLatencyNanos, explanation, Map.of());
    }

    public boolean savesTokens() {
        return netTokenSavings > 0;
    }
}
