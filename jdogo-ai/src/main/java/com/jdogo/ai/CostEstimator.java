package com.jdogo.ai;

import com.jdogo.ai.tokenizer.ModelTokenizer;

import java.util.Locale;

/**
 * Estimates the monthly LLM bill for sending a dataset as minified JSON versus JDogo AUTO.
 * <p>
 * Prompts use the benchmark layout ({@code [instruction]\n\nData:\n<payload>\n\nQuestion: <q>}; AUTO writes
 * {@code Data (N rows):} for row tables). The
 * instruction and data form a stable prefix, so with provider prompt caching that prefix is billed at
 * the cached rate for the given share of calls; the question is always billed at the full input rate.
 * Output tokens are taken as equal for both formats: live runs measured similar answer lengths, but
 * reasoning tokens vary by model, so the saving is on input only.
 */
@com.jdogo.api.Beta
public final class CostEstimator {

    private CostEstimator() {}

    /** Prices in USD per million tokens. Use {@code cachedInputPerM = inputPerM} when the provider has no cache discount. */
    public record Pricing(double inputPerM, double outputPerM, double cachedInputPerM) {
        public Pricing {
            if (inputPerM < 0 || outputPerM < 0 || cachedInputPerM < 0) throw new IllegalArgumentException("prices must be >= 0");
        }
        public static Pricing of(double inputPerM, double outputPerM) { return new Pricing(inputPerM, outputPerM, inputPerM); }
    }

    /**
     * @param callsPerMonth  LLM calls that send this dataset
     * @param question       a representative question (its tokens are added to every call)
     * @param outputTokens   average output tokens per call, reasoning included
     * @param cacheHitRate   share of calls (0..1) whose instruction+data prefix is served from the provider cache
     */
    public record Traffic(long callsPerMonth, String question, int outputTokens, double cacheHitRate) {
        public Traffic {
            if (callsPerMonth < 0 || outputTokens < 0) throw new IllegalArgumentException("calls and output tokens must be >= 0");
            if (cacheHitRate < 0 || cacheHitRate > 1) throw new IllegalArgumentException("cacheHitRate must be in [0, 1]");
            if (question == null) question = "";
        }
    }

    /** Per-format token counts and monthly cost. */
    public record Side(String format, int prefixTokens, int questionTokens, int outputTokens, double costPerCall, double monthlyCost) {}

    public record Estimate(String model, Side json, Side jdogo, double monthlySavings, double savingsPercent,
                           double inputTokenSavingsPercent, String selectedStrategy) {
        public String summary() {
            return String.format(Locale.US,
                    "%s: JSON $%,.2f/month vs JDogo $%,.2f/month -> save $%,.2f (%.1f%% of the bill, %.1f%% of input tokens)",
                    model, json.monthlyCost(), jdogo.monthlyCost(), monthlySavings, savingsPercent, inputTokenSavingsPercent);
        }
    }

    public static Estimate estimate(Object data, String model, Pricing pricing, Traffic traffic) {
        OptimizationResult r = JDogoAI.analyze(data, OptimizationOptions.builder()
                .model(model).question(traffic.question()).build());
        int qTokens = tokens(traffic.question(), model);
        // "Data:\n" before the payload and "\n\nQuestion: " before the question, for both formats.
        int layout = tokens("Data:\n", model) + tokens("\n\nQuestion: ", model);
        int jsonPrefix = r.originalTokens() + layout;
        // AUTO labels row tables with their count ("Data (60 rows):\n"); count the label it really sends.
        int rows = r.selectedFormat() == com.jdogo.api.FormatMode.JSON ? -1 : OptimizationResult.tableRows(r.rawPayload());
        int label = rows < 0 ? tokens("Data:\n", model) : tokens("Data (" + rows + (rows == 1 ? " row" : " rows") + "):\n", model);
        int jdogoPrefix = r.optimizedTokens() + r.instructionOverheadTokens() + label + tokens("\n\nQuestion: ", model)
                + (r.instructionOverheadTokens() > 0 ? tokens("\n\n", model) : 0);
        Side json = side("JSON", jsonPrefix, qTokens, pricing, traffic);
        Side jdogo = side("JDOGO_AUTO", jdogoPrefix, qTokens, pricing, traffic);
        double saved = json.monthlyCost() - jdogo.monthlyCost();
        double pct = json.monthlyCost() > 0 ? 100.0 * saved / json.monthlyCost() : 0.0;
        int jsonIn = jsonPrefix + qTokens, jdIn = jdogoPrefix + qTokens;
        double inPct = jsonIn > 0 ? 100.0 * (jsonIn - jdIn) / jsonIn : 0.0;
        String strategy = r.explanation() == null ? "" : r.explanation();
        return new Estimate(model, json, jdogo, saved, pct, inPct, strategy);
    }

    private static Side side(String name, int prefix, int qTokens, Pricing p, Traffic t) {
        double h = t.cacheHitRate();
        double input = prefix * ((1 - h) * p.inputPerM() + h * p.cachedInputPerM()) + qTokens * p.inputPerM();
        double perCall = (input + t.outputTokens() * p.outputPerM()) / 1_000_000.0;
        return new Side(name, prefix, qTokens, t.outputTokens(), perCall, perCall * t.callsPerMonth());
    }

    private static int tokens(String s, String model) {
        return s == null || s.isEmpty() ? 0 : ModelTokenizer.countTokensForModel(s, model).tokenCount();
    }
}
