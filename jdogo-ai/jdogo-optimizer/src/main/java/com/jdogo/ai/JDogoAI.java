package com.jdogo.ai;

import com.jdogo.ai.tokenizer.ModelTokenizer;
import com.jdogo.ai.tokenizer.TokenCountResult;
import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.mapper.JDogoCoreMapper;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Unified public entry point for adaptive AI serialization and token minimization.
 */
public final class JDogoAI {

    /** Concise, token-efficient instruction template for standard JDogo tables (~14 tokens). */
    public static final String JDOGO_INSTRUCTION_CONCISE =
            "JDogo: '@' header (^P prefix, $S suffix), rows newline-separated, '~' null.";

    /** Concise instruction template for JDogo tables with dictionary encoding (~20 tokens). */
    public static final String JDOGO_INSTRUCTION_DICT =
            "JDogo: '@' header (dictionary '@v1;v2' indexed 0,1..), rows newline-separated, '~' null.";

    /** Legacy descriptive instruction for backward compatibility. */
    public static final String JDOGO_INSTRUCTION =
            "The following data is formatted in JDogo (compact tabular format): '@' specifies column headers, " +
            "rows are newline-separated, and '~' represents null.";

    /**
     * Plain-language instruction that explains only the header features the payload actually uses.
     * Live traces showed reasoning models spending hundreds of tokens decoding the terse
     * "^P prefix, $S suffix" line and misaligning columns when a constant column ("col=V")
     * was present but unexplained.
     */
    public static String instructionFor(String payload) {
        if (payload == null || payload.isEmpty() || payload.charAt(0) != '@') return JDOGO_INSTRUCTION_CONCISE;
        int nl = payload.indexOf('\n');
        String header = nl < 0 ? payload.substring(1) : payload.substring(1, nl);
        String body = nl < 0 ? "" : payload.substring(nl + 1);
        if (header.contains(";") || header.contains("+")) {
            return header.contains(";") ? JDOGO_INSTRUCTION_DICT : JDOGO_INSTRUCTION_CONCISE;
        }
        boolean keyed = header.startsWith("{}");
        boolean objCol = false, listCol = false;
        if (keyed) header = header.substring(2);
        if (header.contains("[]{")) listCol = true;
        if (header.replace("[]{", "").contains("{")) objCol = true;
        boolean constCol = false, pfx = false, sfx = false;
        for (String spec : header.replaceAll("[\\[\\]{}]", ",").split(",")) {
            int eq = spec.indexOf('='), car = spec.indexOf('^'), dol = spec.indexOf('$');
            int nameEnd = spec.length();
            for (int i : new int[]{eq, car, dol}) if (i >= 0 && i < nameEnd) nameEnd = i;
            if (nameEnd == eq && eq >= 0) constCol = true;
            if (car >= 0 && (eq < 0 || car < eq)) pfx = true;
            if (dol >= 0 && (eq < 0 || dol < eq)) sfx = true;
        }
        boolean nulls = body.startsWith("~,") || body.contains(",~,") || body.contains(",~\n")
                || body.contains("\n~,") || body.endsWith(",~");
        StringBuilder sb = new StringBuilder("Data is a CSV table: the first line (after '@') names the columns, then one row per line.");
        if (keyed) sb.append(" '@{}': each row starts with its key name.");
        if (objCol) sb.append(" 'col{a,b}': the object's fields a, b fill that many cells in the row.");
        if (listCol) sb.append(" 'col[]{a,b}': a list in [ ], items separated by ';', each item's a, b separated by ','.");
        if (constCol) sb.append(" 'col=V' means every row has value V; that column is not repeated in the rows.");
        if (pfx && sfx) sb.append(" 'col^P' / 'col$S': add P before / S after every value of that column.");
        else if (pfx) sb.append(" 'col^P': add P before every value of that column.");
        else if (sfx) sb.append(" 'col$S': add S after every value of that column.");
        if (nulls) sb.append(" '~' is null.");
        return sb.toString();
    }

    public static final String TOON_INSTRUCTION =
            "The following data is formatted in TOON format.";

    private static final JDogoMapper JSON_MAPPER = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.JSON).build());
    private static final JDogoMapper COMPACT_MAPPER = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.COMPACT).build());

    private JDogoAI() {}

    public static OptimizationResult optimize(Object data) {
        return optimize(data, OptimizationOptions.builder().build());
    }

    public static OptimizationResult optimize(Object data, OptimizationOptions options) {
        if (options == null) {
            options = OptimizationOptions.builder().build();
        }

        // 1. Compact JSON baseline (production compact minified JSON)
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

        // 2. Forced JSON mode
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

        // 3. Forced TOON mode
        if (options.mode() == OptimizationMode.FORCE_TOON) {
            try {
                long t0 = System.nanoTime();
                JDogoMapper toonMapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TOON).build());
                String toonPayload = toonMapper.encode(data);
                long latencyNs = System.nanoTime() - t0;
                String instr = options.includeFormatInstructions() ? TOON_INSTRUCTION : "";
                int instrTokens = instr.isEmpty() ? 0 : ModelTokenizer.countTokensForModel(instr, options.model()).tokenCount();
                int rawTokens = ModelTokenizer.countTokensForModel(toonPayload, options.model()).tokenCount();
                int netTokens = baseTokens - (rawTokens + instrTokens);
                double netSavingsPct = baseTokens > 0 ? (netTokens / (double) baseTokens) * 100.0 : 0.0;
                String finalPayload = instr.isEmpty() ? toonPayload : instr + "\n\n" + toonPayload;

                return new OptimizationResult(
                        FormatMode.TOON,
                        finalPayload,
                        baseBytes,
                        finalPayload.getBytes(StandardCharsets.UTF_8).length,
                        baseTokens,
                        rawTokens,
                        instrTokens,
                        netTokens,
                        netSavingsPct,
                        jsonTokenRes.method(),
                        latencyNs,
                        "Forced TOON format"
                );
            } catch (Exception e) {
                return fallbackJson(jsonPayload, baseTokens, baseBytes, jsonTokenRes, "TOON encoding failed: " + e.getMessage());
            }
        }

        // 4. Candidate Evaluation for JDogo
        Map<String, OptimizationResult.CandidateMetric> candidateMetrics = new LinkedHashMap<>();
        long startNs = System.nanoTime();

        // Candidate A: JDogo Standard (fast structural schema hoisting, no dictionary indirection, raw CSV)
        String standardPayload = DocCodec.encodeStandard(data);
        long tStandard = System.nanoTime() - startNs;
        int standardRawTokens = ModelTokenizer.countTokensForModel(standardPayload, options.model()).tokenCount();
        String standardInstr = options.includeFormatInstructions()
                ? (options.mode() == OptimizationMode.AUTO ? instructionFor(standardPayload) : JDOGO_INSTRUCTION_CONCISE) : "";
        int standardInstrTokens = standardInstr.isEmpty() ? 0 :
                ModelTokenizer.countTokensForModel(standardInstr, options.model()).tokenCount();
        candidateMetrics.put("JDOGO_STANDARD", new OptimizationResult.CandidateMetric(
                "JDOGO_STANDARD", standardRawTokens, standardInstrTokens,
                standardRawTokens + standardInstrTokens,
                standardPayload.getBytes(StandardCharsets.UTF_8).length, tStandard
        ));

        // Candidate B: JDogo Legible (constants, boundary-cut prefixes and suffixes; no dictionary, deltas, or dittos)
        long tLegibleStart = System.nanoTime();
        String legiblePayload = DocCodec.encodeLegible(data);
        long tLegible = System.nanoTime() - tLegibleStart;
        int legibleRawTokens = ModelTokenizer.countTokensForModel(legiblePayload, options.model()).tokenCount();
        String legibleInstr = options.includeFormatInstructions() ? JDOGO_INSTRUCTION_CONCISE : "";
        int legibleInstrTokens = legibleInstr.isEmpty() ? 0 :
                ModelTokenizer.countTokensForModel(legibleInstr, options.model()).tokenCount();
        candidateMetrics.put("JDOGO_LEGIBLE", new OptimizationResult.CandidateMetric(
                "JDOGO_LEGIBLE", legibleRawTokens, legibleInstrTokens,
                legibleRawTokens + legibleInstrTokens,
                legiblePayload.getBytes(StandardCharsets.UTF_8).length, tLegible
        ));

        // Candidate B2: JDogo Legible-Keys (Legible, but identifier columns keep their full values).
        // AUTO uses this one: stripping key prefixes (TX_100042 -> 100042) cost lookup accuracy in live runs.
        long tKeysStart = System.nanoTime();
        String legibleKeysPayload = DocCodec.encodeLegibleKeys(data);
        long tKeys = System.nanoTime() - tKeysStart;
        int legibleKeysRawTokens = ModelTokenizer.countTokensForModel(legibleKeysPayload, options.model()).tokenCount();
        String legibleKeysInstr = options.includeFormatInstructions() ? instructionFor(legibleKeysPayload) : "";
        int legibleKeysInstrTokens = legibleKeysInstr.isEmpty() ? 0 :
                ModelTokenizer.countTokensForModel(legibleKeysInstr, options.model()).tokenCount();
        candidateMetrics.put("JDOGO_LEGIBLE_KEYS", new OptimizationResult.CandidateMetric(
                "JDOGO_LEGIBLE_KEYS", legibleKeysRawTokens, legibleKeysInstrTokens,
                legibleKeysRawTokens + legibleKeysInstrTokens,
                legibleKeysPayload.getBytes(StandardCharsets.UTF_8).length, tKeys
        ));

        // Candidate C: JDogo Optimized (calibrated dictionary, delta, and leaf optimization)
        long tOptStart = System.nanoTime();
        String optimizedPayload = DocCodec.encodeOptimized(data);
        long tOpt = System.nanoTime() - tOptStart;
        int optRawTokens = ModelTokenizer.countTokensForModel(optimizedPayload, options.model()).tokenCount();
        boolean hasDict = false;
        boolean hasPrefix = false;
        try {
            com.jdogo.core.doc.DocCodec.CompiledSchema schema = com.jdogo.core.doc.DocCodec.compile(data);
            if (schema != null) {
                hasDict = schema.hasDict();
                hasPrefix = schema.hasPrefix();
            }
        } catch (Exception ignored) {
            hasDict = optimizedPayload.contains("@") && optimizedPayload.indexOf('\n') > 0
                    && optimizedPayload.substring(0, optimizedPayload.indexOf('\n')).indexOf('@', 1) > 0;
            hasPrefix = optimizedPayload.contains("^");
        }
        String optInstr = options.includeFormatInstructions() ?
                (hasDict ? JDOGO_INSTRUCTION_DICT : JDOGO_INSTRUCTION_CONCISE) : "";
        int optInstrTokens = optInstr.isEmpty() ? 0 :
                ModelTokenizer.countTokensForModel(optInstr, options.model()).tokenCount();
        candidateMetrics.put("JDOGO_OPTIMIZED", new OptimizationResult.CandidateMetric(
                "JDOGO_OPTIMIZED", optRawTokens, optInstrTokens,
                optRawTokens + optInstrTokens,
                optimizedPayload.getBytes(StandardCharsets.UTF_8).length, tOpt
        ));

        long totalLatencyNs = System.nanoTime() - startNs;

        // Selection Logic based on Mode & Objective
        String selectedPayload;
        String selectedInstr;
        int selectedRawTokens;
        int selectedInstrTokens;
        FormatMode selectedFormat = FormatMode.COMPACT;
        String strategyName;

        if (options.mode() == OptimizationMode.FORCE_JDOGO_STANDARD) {
            selectedPayload = standardPayload;
            selectedInstr = standardInstr;
            selectedRawTokens = standardRawTokens;
            selectedInstrTokens = standardInstrTokens;
            strategyName = "JDOGO_STANDARD";
        } else if (options.mode() == OptimizationMode.FORCE_JDOGO_LEGIBLE) {
            selectedPayload = legiblePayload;
            selectedInstr = legibleInstr;
            selectedRawTokens = legibleRawTokens;
            selectedInstrTokens = legibleInstrTokens;
            strategyName = "JDOGO_LEGIBLE";
        } else if (options.mode() == OptimizationMode.FORCE_JDOGO || options.mode() == OptimizationMode.FORCE_JDOGO_DICTIONARY
                || options.mode() == OptimizationMode.FORCE_JDOGO_NUMERIC) {
            selectedPayload = optimizedPayload;
            selectedInstr = optInstr;
            selectedRawTokens = optRawTokens;
            selectedInstrTokens = optInstrTokens;
            strategyName = "JDOGO_OPTIMIZED";
        } else {
            // Mode is AUTO
            int estimatedRowCount = 0;
            if (data instanceof Collection<?> c) {
                estimatedRowCount = c.size();
            } else if (data instanceof Object[] a) {
                estimatedRowCount = a.length;
            } else if (data instanceof Map<?, ?> m) {
                if (m.size() == 1 && m.values().iterator().next() instanceof Map<?, ?> innerMap) {
                    estimatedRowCount = innerMap.size();
                } else if (m.size() == 1 && m.values().iterator().next() instanceof Collection<?> innerColl) {
                    estimatedRowCount = innerColl.size();
                } else {
                    estimatedRowCount = m.size();
                }
            }

            AccuracyRiskEstimator.RiskAssessment assessment = AccuracyRiskEstimator.assess(estimatedRowCount, optimizedPayload, options.model(), hasDict, hasPrefix);

            boolean isConservativeAccuracyFirst = options.policy() == OptimizationPolicy.ACCURACY_FIRST
                    || options.objective() == OptimizationObjective.ACCURACY_FIRST;

            // In ACCURACY_FIRST:
            // 1. Any enterprise/multi-row table (>= 20 rows) with dictionary indirection is barred.
            // 2. Any model with riskLevel != LOW is barred from dictionary indirection.
            // 3. Any unvalidated/unknown model defaults strictly to JDogo Standard or JSON.
            // 4. Efficiency Invariant: Never select Optimized if total tokens >= Standard Columnar.
            boolean accuracyRisk = isConservativeAccuracyFirst && (
                    assessment.riskLevel() != AccuracyRiskEstimator.RiskLevel.LOW
                    || estimatedRowCount >= 20
                    || AccuracyRiskEstimator.isUnvalidatedModel(options.model())
            );

            int totalStandard = standardRawTokens + standardInstrTokens;
            int totalLegible = legibleKeysRawTokens + legibleKeysInstrTokens;
            int totalOpt = optRawTokens + optInstrTokens;

            // Efficiency Invariant: Never select Optimized if total prompt tokens are >= Legible/Standard Columnar
            boolean optMoreEfficient = totalOpt < totalLegible && totalOpt < totalStandard;

            if (options.objective() == OptimizationObjective.MAX_THROUGHPUT || accuracyRisk || !optMoreEfficient) {
                // In MAX_THROUGHPUT, conservative ACCURACY_FIRST, or when dictionary declarations negate token savings:
                // Use key-preserving Legible JDogo: affix/constant hoisting on non-key columns, identifiers kept verbatim
                if (totalLegible <= totalStandard) {
                    selectedPayload = legibleKeysPayload;
                    selectedInstr = legibleKeysInstr;
                    selectedRawTokens = legibleKeysRawTokens;
                    selectedInstrTokens = legibleKeysInstrTokens;
                    strategyName = "JDOGO_LEGIBLE_KEYS";
                } else {
                    selectedPayload = standardPayload;
                    selectedInstr = standardInstr;
                    selectedRawTokens = standardRawTokens;
                    selectedInstrTokens = standardInstrTokens;
                    strategyName = "JDOGO_STANDARD";
                }
            } else {
                // Only allowed when explicitly opted into COMPRESSION_FIRST, or on verified small cohorts with low risk
                selectedPayload = optimizedPayload;
                selectedInstr = optInstr;
                selectedRawTokens = optRawTokens;
                selectedInstrTokens = optInstrTokens;
                strategyName = "JDOGO_OPTIMIZED";
            }

            int netTokens = baseTokens - (selectedRawTokens + selectedInstrTokens);
            // Automatic fallback to JSON if net savings are negative
            if (netTokens <= 0) {
                return fallbackJson(jsonPayload, baseTokens, baseBytes, jsonTokenRes,
                        String.format(Locale.US, "Auto selected JSON: format instructions overhead (%d tokens) negated payload token savings (%d vs %d JSON)",
                                selectedInstrTokens, selectedRawTokens, baseTokens));
            }
        }

        int netSavings = baseTokens - (selectedRawTokens + selectedInstrTokens);
        double netSavingsPct = baseTokens > 0 ? (netSavings / (double) baseTokens) * 100.0 : 0.0;

        String finalPayload = selectedInstr.isEmpty() ? selectedPayload :
                selectedInstr + "\n\n" + selectedPayload;

        String explanation = String.format(Locale.US,
                "Selected %s (%s): %d tokens + %d instruction tokens vs %d JSON tokens (%+.1f%% net savings)",
                selectedFormat, strategyName, selectedRawTokens, selectedInstrTokens, baseTokens, netSavingsPct);

        return new OptimizationResult(
                selectedFormat,
                finalPayload,
                baseBytes,
                finalPayload.getBytes(StandardCharsets.UTF_8).length,
                baseTokens,
                selectedRawTokens,
                selectedInstrTokens,
                netSavings,
                netSavingsPct,
                jsonTokenRes.method(),
                totalLatencyNs,
                explanation,
                candidateMetrics,
                selectedInstr,
                selectedPayload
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
                reason,
                Map.of("JSON", new OptimizationResult.CandidateMetric("JSON", tokens, 0, tokens, bytes, 0L)),
                "",
                json
        );
    }
}
