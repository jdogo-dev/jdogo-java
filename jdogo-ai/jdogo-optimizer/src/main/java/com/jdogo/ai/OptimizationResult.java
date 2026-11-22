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
        Map<String, CandidateMetric> candidateMetrics,
        String instruction,
        String rawPayload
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
            String explanation,
            Map<String, CandidateMetric> candidateMetrics
    ) {
        this(selectedFormat, encodedPayload, originalBytes, optimizedBytes, originalTokens, optimizedTokens,
                instructionOverheadTokens, netTokenSavings, netTokenSavingsPercent, measurementMethod,
                encodingLatencyNanos, explanation, candidateMetrics, "", encodedPayload);
    }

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
                encodingLatencyNanos, explanation, Map.of(), "", encodedPayload);
    }

    /**
     * Formats a complete model prompt with the data before the question:
     * [Instruction]\n\nData:\n[RawPayload]\n\nQuestion: [Question]
     * <p>
     * Instruction and data form a stable prefix, so providers with prompt caching can reuse it
     * across different questions over the same data.
     *
     * @param question the user or evaluation prompt question
     * @return structured, token-optimized prompt string
     */
    public String formatPrompt(String question) {
        String data = (rawPayload != null && !rawPayload.isEmpty()) ? rawPayload : encodedPayload;
        return layout(instruction, data, question);
    }

    /** Previous layout ([Instruction]\n\n[Question]\n\nData:\n[Payload]), kept for reproducing older runs. */
    public String formatPromptQuestionFirst(String question) {
        String data = (rawPayload != null && !rawPayload.isEmpty()) ? rawPayload : encodedPayload;
        if (instruction == null || instruction.isEmpty()) {
            return question + "\n\nData:\n" + data;
        }
        return instruction + "\n\n" + question + "\n\nData:\n" + data;
    }

    /** Canonical prompt layout shared by every format in the benchmarks. */
    public static String layout(String instruction, String data, String question) {
        String head = (instruction == null || instruction.isEmpty()) ? "" : instruction + "\n\n";
        return head + "Data:\n" + data + "\n\nQuestion: " + question;
    }

    public boolean savesTokens() {
        return netTokenSavings > 0;
    }
}
