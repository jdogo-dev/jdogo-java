package com.jdogo.ai;

import com.jdogo.ai.tokenizer.ModelTokenizer;
import com.jdogo.ai.tokenizer.TokenCountResult;
import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.core.mapper.JDogoCoreMapper;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class JDogoAI {

    public static final String JDOGO_INSTRUCTION =
            "The following data is formatted in JDogo (compact tabular format): '@' specifies column headers, " +
            "rows are pipe-separated '|', and '~' represents null.";

    public static final String TOON_INSTRUCTION =
            "The following data is formatted in TOON format.";

    private static final JDogoMapper JSON_MAPPER = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.JSON).build());
    private static final JDogoMapper COMPACT_MAPPER = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.COMPACT).build());
    private static final JDogoMapper TYPED_MAPPER = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TYPED).build());

    private JDogoAI() {}

    public static OptimizationResult optimize(Object data) {
        return optimize(data, OptimizationOptions.builder().build());
    }

    public static OptimizationResult optimize(Object data, OptimizationOptions options) {
        if (options == null) {
            options = OptimizationOptions.builder().build();
        }

        // 1. Compact JSON baseline (production compact JSON)
        String jsonPayload = JSON_MAPPER.encode(data);
        byte[] jsonBytes = jsonPayload.getBytes(StandardCharsets.UTF_8);
        TokenCountResult jsonTokenRes = ModelTokenizer.countTokensForModel(jsonPayload, options.model());
        int baseTokens = jsonTokenRes.tokenCount();
        int baseBytes = jsonBytes.length;

        if (data == null) {
            return new OptimizationResult(
                    FormatMode.JSON,
                    jsonPayload,
                    baseBytes,
                    baseBytes,
                    baseTokens,
                    baseTokens,
                    0,
                    0,
                    0.0,
                    jsonTokenRes.method(),
                    0L,
                    "Input is null"
            );
        }

        // 2. Evaluate forced modes
        if (options.mode() == OptimizationMode.FORCE_JSON) {
            return new OptimizationResult(
                    FormatMode.JSON,
                    jsonPayload,
                    baseBytes,
                    baseBytes,
                    baseTokens,
                    baseTokens,
                    0,
                    0,
                    0.0,
                    jsonTokenRes.method(),
                    0L,
                    "Forced JSON format"
            );
        }

        long startNs = System.nanoTime();
        String candidatePayload;
        FormatMode candidateFormat;
        String instructionText = "";

        if (options.mode() == OptimizationMode.FORCE_TOON) {
            try {
                JDogoMapper toonMapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TOON).build());
                candidatePayload = toonMapper.encode(data);
                candidateFormat = FormatMode.TOON;
                instructionText = options.includeFormatInstructions() ? TOON_INSTRUCTION : "";
            } catch (Exception e) {
                return fallbackJson(jsonPayload, baseTokens, baseBytes, jsonTokenRes, "TOON encoding failed: " + e.getMessage());
            }
        } else {
            // Default JDogo candidate: COMPACT
            candidatePayload = COMPACT_MAPPER.encode(data);
            candidateFormat = FormatMode.COMPACT;
            instructionText = options.includeFormatInstructions() ? JDOGO_INSTRUCTION : "";
        }

        long latencyNs = System.nanoTime() - startNs;
        byte[] candidateBytes = candidatePayload.getBytes(StandardCharsets.UTF_8);
        TokenCountResult candidateTokenRes = ModelTokenizer.countTokensForModel(candidatePayload, options.model());
        int candidateTokens = candidateTokenRes.tokenCount();

        int instructionTokens = instructionText.isEmpty() ? 0 :
                ModelTokenizer.countTokensForModel(instructionText, options.model()).tokenCount();

        int netSavings = baseTokens - (candidateTokens + instructionTokens);
        double netSavingsPct = baseTokens > 0 ? (netSavings / (double) baseTokens) * 100.0 : 0.0;

        // Auto selection logic
        if (options.mode() == OptimizationMode.AUTO) {
            // If net tokens not saved (or savings < 2% and bytes not saved), fallback to JSON
            if (netSavings <= 0) {
                return fallbackJson(jsonPayload, baseTokens, baseBytes, jsonTokenRes,
                        String.format(Locale.US, "Auto selected JSON: format instructions overhead (%d tokens) negated payload token savings (%d vs %d)",
                                instructionTokens, candidateTokens, baseTokens));
            }
        }

        String finalPayload = instructionText.isEmpty() ? candidatePayload :
                instructionText + "\n\n" + candidatePayload;

        String explanation = String.format(Locale.US,
                "Selected %s: %d tokens + %d instruction tokens vs %d JSON tokens (%+.1f%% net savings)",
                candidateFormat, candidateTokens, instructionTokens, baseTokens, netSavingsPct);

        return new OptimizationResult(
                candidateFormat,
                finalPayload,
                baseBytes,
                candidateBytes.length + instructionText.getBytes(StandardCharsets.UTF_8).length,
                baseTokens,
                candidateTokens,
                instructionTokens,
                netSavings,
                netSavingsPct,
                candidateTokenRes.method(),
                latencyNs,
                explanation
        );
    }

    private static OptimizationResult fallbackJson(String json, int tokens, int bytes, TokenCountResult tokenRes, String reason) {
        return new OptimizationResult(
                FormatMode.JSON,
                json,
                bytes,
                bytes,
                tokens,
                tokens,
                0,
                0,
                0.0,
                tokenRes.method(),
                0L,
                reason
        );
    }
}
