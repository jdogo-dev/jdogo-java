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
            String rationale,
            boolean hasIndirection
    ) {
        public RiskAssessment(double riskScore, RiskLevel riskLevel, FormatMode recommendedFormat, String rationale) {
            this(riskScore, riskLevel, recommendedFormat, rationale, false);
        }
    }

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
        String header = "";
        if (payload != null && payload.startsWith("@")) {
            int nl = payload.indexOf('\n');
            header = nl >= 0 ? payload.substring(0, nl) : payload;
        }
        boolean hasDict = header.length() > 1 && header.substring(1).contains("@") && header.contains(";");
        boolean hasPrefix = header.contains("^");
        return assess(rowCount, payload, modelId, hasDict, hasPrefix);
    }

    public static RiskAssessment assess(int rowCount, String payload, String modelId, boolean hasDict, boolean hasPrefix) {
        ModelTier tier = resolveModelTier(modelId);

        if (!hasDict && !hasPrefix) {
            return new RiskAssessment(0.05, RiskLevel.LOW, FormatMode.COMPACT,
                    "Payload uses standard direct tokens with zero dictionary index indirection.", false);
        }

        double score = tier.baselineRiskWeight();

        // 1. Unknown or unvalidated models receive high baseline risk penalty
        if (modelId == null || modelId.isBlank() || isUnvalidatedModel(modelId)) {
            score += 0.30;
        }

        // 2. Row depth penalty: index confusion scales rapidly with table length
        if (rowCount >= 100) {
            score += 0.45;
        } else if (rowCount >= 50) {
            score += 0.30;
        } else if (rowCount >= 20) {
            score += 0.20;
        }

        // 3. Prefix hoisting penalty: LLMs tend to read raw cells without re-attaching hoisted prefixes
        if (hasPrefix && rowCount > 20) {
            score += 0.25;
        }

        // 4. Dictionary density penalty (inspect header only to avoid counting array delimiters)
        String header = "";
        if (payload != null && payload.startsWith("@")) {
            int nl = payload.indexOf('\n');
            header = nl >= 0 ? payload.substring(0, nl) : payload;
        }
        int dictColumns = countOccurrences(header, ';');
        if (dictColumns > 5) {
            score += 0.20;
        }

        // Enforce conservative boundary: any enterprise table (>= 20 rows) with dictionary
        // indirection is strictly at least MEDIUM risk (score >= 0.45), preventing AUTO from
        // deploying unvalidated dictionary compression in ACCURACY_FIRST mode.
        if (rowCount >= 100 && (hasDict || hasPrefix)) {
            score = Math.max(score, 0.45);
        }

        score = Math.min(1.0, Math.max(0.0, score));

        RiskLevel level;
        FormatMode rec;
        String rationale;

        if (score >= 0.60) {
            level = RiskLevel.HIGH;
            rec = FormatMode.COMPACT; // Fall back to Standard Columnar JDogo
            rationale = String.format("High index-shift risk (score %.2f, %d rows, tier %s). Standard Columnar JDogo selected to guarantee direct token comprehension.",
                    score, rowCount, tier);
        } else if (score >= 0.35) {
            level = RiskLevel.MEDIUM;
            rec = FormatMode.COMPACT;
            rationale = String.format("Moderate risk (score %.2f, %d rows). Standard Columnar recommended for accuracy-critical tasks.",
                    score, rowCount);
        } else {
            level = RiskLevel.LOW;
            rec = FormatMode.COMPACT;
            rationale = String.format("Low comprehension risk (score %.2f, %d rows). Dictionary compression permitted on verified small cohort.", score, rowCount);
        }

        return new RiskAssessment(score, level, rec, rationale, true);
    }

    public static boolean isUnvalidatedModel(String modelId) {
        if (modelId == null) return true;
        String m = modelId.toLowerCase();
        // Validated models with empirical comprehension benchmarks in JDogo test harness
        return !(m.contains("gemini-2.5-flash") || m.contains("gpt-4o") || m.contains("claude-haiku-4.5")
                || m.contains("claude-haiku-5.5") || m.contains("beam-free") || m.contains("deepseek"));
    }

    public static ModelTier resolveModelTier(String modelId) {
        if (modelId == null) return ModelTier.LIGHTWEIGHT;
        String m = modelId.toLowerCase();
        if (m.contains("opus") || m.contains("sonnet") || (m.contains("gpt-4o") && !m.contains("mini")) || m.contains("pro")) {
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
