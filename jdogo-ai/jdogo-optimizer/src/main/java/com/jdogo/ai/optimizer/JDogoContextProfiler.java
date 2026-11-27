package com.jdogo.ai.optimizer;

import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.ai.tokenizer.ModelTokenizer;
import com.jdogo.core.doc.DocCodec;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * AI Prompt Context Profiler & Token Cost Calculator.
 * Measures exact token reduction, dollar savings, prefill latency reduction,
 * and context capacity expansion across major commercial and open-source LLM providers.
 */
public final class JDogoContextProfiler implements Serializable {

    private static final long serialVersionUID = 1L;

    public record LlmModel(
            String id,
            String displayName,
            double inputCostPerMillion,
            double outputCostPerMillion,
            int contextWindowTokens,
            double estimatedPrefillTokensPerSec
    ) implements Serializable {}

    /*
     * The presets below are examples: list prices the providers published in late 2024, and rough
     * prefill speeds. Prices change and newer models exist, so for real estimates pass your own list
     * to JDogoContextProfiler(List) with today's prices.
     */
    public static final LlmModel GPT_4O = new LlmModel(
            "gpt-4o", "GPT-4o (OpenAI)", 2.50, 10.00, 128_000, 150.0
    );

    public static final LlmModel GPT_4O_MINI = new LlmModel(
            "gpt-4o-mini", "GPT-4o Mini (OpenAI)", 0.15, 0.60, 128_000, 250.0
    );

    public static final LlmModel CLAUDE_3_5_SONNET = new LlmModel(
            "claude-3-5-sonnet", "Claude 3.5 Sonnet (Anthropic)", 3.00, 15.00, 200_000, 130.0
    );

    public static final LlmModel CLAUDE_3_5_HAIKU = new LlmModel(
            "claude-3-5-haiku", "Claude 3.5 Haiku (Anthropic)", 0.80, 4.00, 200_000, 220.0
    );

    public static final LlmModel GEMINI_1_5_PRO = new LlmModel(
            "gemini-1-5-pro", "Gemini 1.5 Pro (Google)", 1.25, 5.00, 2_000_000, 180.0
    );

    public static final LlmModel GEMINI_1_5_FLASH = new LlmModel(
            "gemini-1-5-flash", "Gemini 1.5 Flash (Google)", 0.075, 0.30, 1_000_000, 350.0
    );

    public static final LlmModel DEEPSEEK_V3 = new LlmModel(
            "deepseek-v3", "DeepSeek-V3", 0.14, 0.28, 64_000, 200.0
    );

    public static final LlmModel LLAMA_3_8B = new LlmModel(
            "llama-3-8b", "Llama 3 8B (Local)", 0.00, 0.00, 128_000, 80.0
    );

    public static final List<LlmModel> POPULAR_MODELS = List.of(
            GPT_4O,
            CLAUDE_3_5_SONNET,
            GEMINI_1_5_PRO,
            GPT_4O_MINI,
            GEMINI_1_5_FLASH,
            DEEPSEEK_V3,
            LLAMA_3_8B
    );

    public record ModelCostSavings(
            LlmModel model,
            double baselineCostPerCall,
            double jdogoCostPerCall,
            double savingsPerCall,
            double savingsPer10kCalls,
            double savingsPer100kCalls,
            double savingsPer1mCalls,
            double savingsPercent,
            double prefillLatencyReductionMs,
            double contextUsagePercentBefore,
            double contextUsagePercentAfter
    ) implements Serializable {}

    public record ContextEconomyReport(
            int baselineBytes,
            int jdogoBytes,
            double byteReductionPercent,
            int baselineTokens,
            int jdogoTokens,
            int tokensSaved,
            double tokenReductionPercent,
            double capacityMultiplier,
            List<ModelCostSavings> modelSavings,
            String summaryHeadline
    ) implements Serializable {

        public String formattedMarkdownTable() {
            StringBuilder sb = new StringBuilder();
            sb.append("| Model | Baseline Cost (10k) | JDogo Cost (10k) | Savings (10k) | Savings (1M) | TTFT Reduction |\n");
            sb.append("| :--- | :--- | :--- | :--- | :--- | :--- |\n");
            for (ModelCostSavings s : modelSavings) {
                sb.append(String.format(Locale.US, "| **%s** | $%.2f | $%.2f | **$%.2f (%.1f%%)** | **$%.2f** | -%.0f ms |\n",
                        s.model().displayName(),
                        s.baselineCostPerCall() * 10_000,
                        s.jdogoCostPerCall() * 10_000,
                        s.savingsPer10kCalls(),
                        s.savingsPercent(),
                        s.savingsPer1mCalls(),
                        s.prefillLatencyReductionMs()
                ));
            }
            return sb.toString();
        }
    }

    private final List<LlmModel> models;

    public JDogoContextProfiler() {
        this(POPULAR_MODELS);
    }

    public JDogoContextProfiler(List<LlmModel> models) {
        this.models = models != null ? List.copyOf(models) : POPULAR_MODELS;
    }

    /**
     * Profiles a dataset by encoding it to JSON and JDogo, then calculating real LLM context economies.
     */
    public ContextEconomyReport profile(Object dataset) {
        if (dataset == null) {
            return profileTokens(1, 1, 4, 4);
        }
        String jdogoText = DocCodec.encode(dataset);
        int jdogoBytes = jdogoText != null ? jdogoText.getBytes(StandardCharsets.UTF_8).length : 0;
        int jdogoTokens = jdogoText != null ? ModelTokenizer.countTokens(jdogoText, EncodingType.O200K_BASE) : 0;

        // Estimate JSON baseline
        String jsonText;
        try {
            com.jdogo.api.JDogoMapper jsonMapper = com.jdogo.core.mapper.JDogoCoreMapper.create(
                    com.jdogo.api.JDogoConfig.builder().formatMode(com.jdogo.api.FormatMode.JSON).build()
            );
            jsonText = jsonMapper.encode(dataset);
        } catch (Exception e) {
            jsonText = jdogoText;
        }
        int jsonBytes = jsonText.getBytes(StandardCharsets.UTF_8).length;
        int jsonTokens = ModelTokenizer.countTokens(jsonText, EncodingType.O200K_BASE);

        return profileTokens(jsonTokens, jdogoTokens, jsonBytes, jdogoBytes);
    }

    /**
     * Profiles explicit token counts and byte sizes.
     */
    public ContextEconomyReport profileTokens(int baselineTokens, int jdogoTokens, int baselineBytes, int jdogoBytes) {
        int tokensSaved = Math.max(0, baselineTokens - jdogoTokens);
        double tokenReductionPercent = baselineTokens > 0 ? (tokensSaved * 100.0) / baselineTokens : 0.0;
        double byteReductionPercent = baselineBytes > 0 ? (Math.max(0, baselineBytes - jdogoBytes) * 100.0) / baselineBytes : 0.0;
        double capacityMultiplier = jdogoTokens > 0 ? ((double) baselineTokens / jdogoTokens) : 1.0;

        List<ModelCostSavings> savingsList = new ArrayList<>(models.size());
        for (LlmModel m : models) {
            double baseCost = (baselineTokens / 1_000_000.0) * m.inputCostPerMillion();
            double jdogoCost = (jdogoTokens / 1_000_000.0) * m.inputCostPerMillion();
            double diff = baseCost - jdogoCost;
            double savingsPer10k = diff * 10_000;
            double savingsPer100k = diff * 100_000;
            double savingsPer1m = diff * 1_000_000;

            double latencyReductionMs = m.estimatedPrefillTokensPerSec() > 0
                    ? (tokensSaved / m.estimatedPrefillTokensPerSec()) * 1000.0
                    : 0.0;

            double ctxBefore = m.contextWindowTokens() > 0 ? (baselineTokens * 100.0) / m.contextWindowTokens() : 0.0;
            double ctxAfter = m.contextWindowTokens() > 0 ? (jdogoTokens * 100.0) / m.contextWindowTokens() : 0.0;

            savingsList.add(new ModelCostSavings(
                    m,
                    baseCost,
                    jdogoCost,
                    diff,
                    savingsPer10k,
                    savingsPer100k,
                    savingsPer1m,
                    tokenReductionPercent,
                    latencyReductionMs,
                    ctxBefore,
                    ctxAfter
            ));
        }

        String headline = String.format(Locale.US,
                "JDogo cuts prompt token overhead by %.1f%% (%d tokens saved per request), expanding context capacity by %.2fx.",
                tokenReductionPercent, tokensSaved, capacityMultiplier
        );

        return new ContextEconomyReport(
                baselineBytes,
                jdogoBytes,
                byteReductionPercent,
                baselineTokens,
                jdogoTokens,
                tokensSaved,
                tokenReductionPercent,
                capacityMultiplier,
                savingsList,
                headline
        );
    }
}
