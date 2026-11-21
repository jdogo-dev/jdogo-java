package com.jdogo.ai.tokenizer;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingRegistry;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ModelTokenizer {

    private static final EncodingRegistry REGISTRY;
    private static final Encoding O200K;
    private static final Encoding CL100K;
    private static final Encoding R50K;
    private static final Encoding P50K;

    static {
        EncodingRegistry registry = null;
        Encoding o200k = null;
        Encoding cl100k = null;
        Encoding r50k = null;
        Encoding p50k = null;
        try {
            registry = Encodings.newDefaultEncodingRegistry();
            o200k = registry.getEncoding(com.knuddels.jtokkit.api.EncodingType.O200K_BASE);
            cl100k = registry.getEncoding(com.knuddels.jtokkit.api.EncodingType.CL100K_BASE);
            r50k = registry.getEncoding(com.knuddels.jtokkit.api.EncodingType.R50K_BASE);
            p50k = registry.getEncoding(com.knuddels.jtokkit.api.EncodingType.P50K_BASE);
        } catch (Throwable ignored) {
        }
        REGISTRY = registry;
        O200K = o200k;
        CL100K = cl100k;
        R50K = r50k;
        P50K = p50k;
    }

    private static final Pattern HEURISTIC_PATTERN = Pattern.compile(
            "\\p{L}+|\\d{1,3}|[\\r\\n]+|\\s+|[^\\s\\p{L}\\d]+"
    );

    private ModelTokenizer() {}

    public static int countTokens(String text) {
        return countTokens(text, EncodingType.O200K_BASE);
    }

    public static int countTokens(String text, EncodingType encoding) {
        return countTokensDetailed(text, encoding).tokenCount();
    }

    public static TokenCountResult countTokensDetailed(String text, EncodingType encoding) {
        if (text == null || text.isEmpty()) {
            return new TokenCountResult(0, MeasurementMethod.EXACT_BPE, encoding != null ? encoding.name() : "NONE");
        }

        EncodingType type = encoding != null ? encoding : EncodingType.O200K_BASE;

        switch (type) {
            case O200K_BASE:
                if (O200K != null) {
                    return TokenCountResult.exact(O200K.countTokens(text), "o200k_base");
                }
                break;
            case CL100K_BASE:
                if (CL100K != null) {
                    return TokenCountResult.exact(CL100K.countTokens(text), "cl100k_base");
                }
                break;
            case R50K_BASE:
                if (R50K != null) {
                    return TokenCountResult.exact(R50K.countTokens(text), "r50k_base");
                }
                break;
            case P50K_BASE:
                if (P50K != null) {
                    return TokenCountResult.exact(P50K.countTokens(text), "p50k_base");
                }
                break;
            case CLAUDE_ESTIMATE:
                // Anthropic Claude average: ~3.5 chars/token for technical/structured text
                int claudeCount = Math.max(1, (int) Math.ceil(text.length() / 3.5));
                return TokenCountResult.estimate(claudeCount, "claude-calibrated-estimate");
            case GEMINI_ESTIMATE:
                // Google Gemini average: ~3.8 chars/token for structured text
                int geminiCount = Math.max(1, (int) Math.ceil(text.length() / 3.8));
                return TokenCountResult.estimate(geminiCount, "gemini-calibrated-estimate");
            case HEURISTIC:
                return TokenCountResult.heuristic(countHeuristicRegex(text));
        }

        return TokenCountResult.heuristic(countHeuristicRegex(text));
    }

    public static TokenCountResult countTokensForModel(String text, String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return countTokensDetailed(text, EncodingType.O200K_BASE);
        }
        String lower = modelName.toLowerCase();
        if (lower.contains("gpt-4o") || lower.contains("o1") || lower.contains("o3") || lower.contains("omni")) {
            return countTokensDetailed(text, EncodingType.O200K_BASE);
        } else if (lower.contains("gpt-4") || lower.contains("gpt-3.5") || lower.contains("cl100k")) {
            return countTokensDetailed(text, EncodingType.CL100K_BASE);
        } else if (lower.contains("claude") || lower.contains("anthropic")) {
            return countTokensDetailed(text, EncodingType.CLAUDE_ESTIMATE);
        } else if (lower.contains("gemini")) {
            return countTokensDetailed(text, EncodingType.GEMINI_ESTIMATE);
        } else if (REGISTRY != null) {
            Optional<Encoding> enc = REGISTRY.getEncodingForModel(modelName);
            if (enc.isPresent()) {
                return TokenCountResult.exact(enc.get().countTokens(text), modelName);
            }
        }
        return countTokensDetailed(text, EncodingType.O200K_BASE);
    }

    private static int countHeuristicRegex(String text) {
        Matcher matcher = HEURISTIC_PATTERN.matcher(text);
        int tokens = 0;
        while (matcher.find()) {
            tokens++;
        }
        return Math.max(1, tokens);
    }
}
