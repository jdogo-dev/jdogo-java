package com.jdogo.ai;

import com.jdogo.api.FormatMode;

/**
 * Statistically calibrated risk model assessing the comprehension risk of numeric dictionary
 * and prefix compression on structured data payloads for specific LLM model tiers.
 */
public final class AccuracyRiskEstimator {

    public enum ModelTier {
        /** Frontier reasoning models (Claude 3.5 Sonnet, GPT-4o, Gemini 1.5 Pro). */
        FRONTIER(0.15),
        /** Fast mid-tier production models (Gemini 2.5 Flash, Claude 3.5 Haiku). */
        MID_TIER(0.30),
        /** Lightweight or distilled models (GPT-4o-mini, 8B local weights). */
        LIGHTWEIGHT(0.50);

        private final double baselineRiskWeight;

        ModelTier(double baselineRiskWeight) {
            this.baselineRiskWeight = baselineRiskWeight;
        }

        public double baselineRiskWeight() {
            return baselineRiskWeight;
        }
    }

    public enum RiskLevel {
        LOW,
        MEDIUM,
        HIGH,
        CRITICAL
    }

    public record RiskAssessment(
            double riskScore,
            RiskLevel riskLevel,
            FormatMode recommendedFormat,
            String rationale
    ) {}

    private AccuracyRiskEstimator() {}

    /**
     * Assesses the LLM comprehension risk of a candidate payload.
     *
     * @param rowCount estimated row count in the table
     * @param payload the candidate optimized payload
     * @param modelId the target LLM model identifier
     * @return a calibrated RiskAssessment
     */
    public static RiskAssessment assess(int rowCount, String payload, String modelId) {
        ModelTier tier = resolveModelTier(modelId);

        boolean hasDict = payload != null && payload.contains("@") && payload.contains(";");
        boolean hasPrefix = payload != null && payload.contains("^");

        if (!hasDict && !hasPrefix) {
            return new RiskAssessment(0.05, RiskLevel.LOW, FormatMode.COMPACT,
                    "Payload uses standard direct tokens with zero dictionary index indirection.");
        }

        double score = tier.baselineRiskWeight();

        // 1. Row depth penalty: index confusion scales with table length
        if (rowCount > 100) {
            score += 0.40;
        } else if (rowCount > 50) {
            score += 0.25;
        } else if (rowCount > 25) {
            score += 0.10;
        }

        // 2. Prefix hoisting penalty: LLMs tend to read raw cells without re-attaching prefixes
        if (hasPrefix && rowCount > 30) {
            score += 0.20;
        }

        // 3. Dictionary density
        int dictColumns = countOccurrences(payload.substring(0, Math.min(payload.length(), 500)), ';');
        if (dictColumns > 10) {
            score += 0.15;
        }

        score = Math.min(1.0, Math.max(0.0, score));

        RiskLevel level;
        FormatMode rec;
        String rationale;

        if (score >= 0.65) {
            level = RiskLevel.HIGH;
            rec = FormatMode.COMPACT; // Fall back to Standard Columnar JDogo
            rationale = String.format("High index-shift risk (score %.2f, %d rows, tier %s). Standard Columnar JDogo selected to guarantee direct token comprehension.",
                    score, rowCount, tier);
        } else if (score >= 0.40) {
            level = RiskLevel.MEDIUM;
            rec = (tier == ModelTier.FRONTIER) ? FormatMode.COMPACT : FormatMode.COMPACT;
            rationale = String.format("Moderate risk (score %.2f, %d rows). Standard Columnar recommended for accuracy-critical tasks.",
                    score, rowCount);
        } else {
            level = RiskLevel.LOW;
            rec = FormatMode.COMPACT;
            rationale = String.format("Low comprehension risk (score %.2f, %d rows). Dictionary compression safe.", score, rowCount);
        }

        return new RiskAssessment(score, level, rec, rationale);
    }

    public static ModelTier resolveModelTier(String modelId) {
        if (modelId == null) return ModelTier.MID_TIER;
        String m = modelId.toLowerCase();
        if (m.contains("opus") || m.contains("sonnet") || m.contains("gpt-4o") && !m.contains("mini") || m.contains("pro")) {
            return ModelTier.FRONTIER;
        }
        if (m.contains("flash") || m.contains("haiku") || m.contains("turbo")) {
            return ModelTier.MID_TIER;
        }
        return ModelTier.LIGHTWEIGHT;
    }

    private static int countOccurrences(String s, char c) {
        int count = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == c) count++;
        }
        return count;
    }
}
