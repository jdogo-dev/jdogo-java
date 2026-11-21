package com.jdogo.ai;

import com.jdogo.ai.tokenizer.MeasurementMethod;
import com.jdogo.api.FormatMode;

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
        String explanation
) {
    public boolean savesTokens() {
        return netTokenSavings > 0;
    }
}
