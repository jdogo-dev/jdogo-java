package com.jdogo.ai;

import com.jdogo.ai.tokenizer.MeasurementMethod;
import com.jdogo.api.FormatMode;

import java.util.Map;

/**
 * Result of adaptive serialization optimization by JDogoAI.
 */
@com.jdogo.api.Beta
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
        String rawPayload,
        OptimizationOptions options,
        String chosenIdColumn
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
            Map<String, CandidateMetric> candidateMetrics,
            String instruction,
            String rawPayload
    ) {
        this(selectedFormat, encodedPayload, originalBytes, optimizedBytes, originalTokens, optimizedTokens,
                instructionOverheadTokens, netTokenSavings, netTokenSavingsPercent, measurementMethod,
                encodingLatencyNanos, explanation, candidateMetrics, instruction, rawPayload, null, null);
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
            String explanation,
            Map<String, CandidateMetric> candidateMetrics
    ) {
        this(selectedFormat, encodedPayload, originalBytes, optimizedBytes, originalTokens, optimizedTokens,
                instructionOverheadTokens, netTokenSavings, netTokenSavingsPercent, measurementMethod,
                encodingLatencyNanos, explanation, candidateMetrics, "", encodedPayload, null, null);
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
                encodingLatencyNanos, explanation, Map.of(), "", encodedPayload, null, null);
    }

    /**
     * Formats a complete model prompt with the data before the question:
     * [Instruction]\n\nData:\n[RawPayload]\n\nQuestion: [Question]
     * <p>
     * Instruction and data form a stable prefix, so providers with prompt caching can reuse it
     * across different questions over the same data.
     * When grounding is enabled in options, eligible count questions are rewritten to list IDs.
     *
     * @param question the user or evaluation prompt question
     * @return structured, token-optimized prompt string
     */
    public String formatPrompt(String question) {
        return formatPrompt(question, this.options);
    }

    /**
     * Formats prompt with optional explicit options override.
     */
    public String formatPrompt(String question, OptimizationOptions opts) {
        String data = (rawPayload != null && !rawPayload.isEmpty()) ? rawPayload : encodedPayload;
        String qToUse = question != null ? question.strip() : "";
        if (opts != null && opts.groundCounts() && JDogoAI.isCountQuestion(qToUse)) {
            int rows = tableRows(data);
            if (rows > 0 && rows <= opts.groundMaxRows()) {
                String idCol = opts.idColumn() != null ? opts.idColumn() : this.chosenIdColumn;
                if (idCol != null) {
                    qToUse = JDogoAI.ground(qToUse, idCol);
                }
            }
        }
        return selectedFormat == FormatMode.JSON ? layout(instruction, data, qToUse)
                : layoutCounted(instruction, data, qToUse, opts == null || opts.numberRows());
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

    /**
     * The layout AUTO uses for JDogo tables: like {@link #layout}, but the data label carries the row count,
     * "Data (60 rows):". On Gemini 2.5 Flash this raised exact answers to counting questions from 20/66 to
     * 29/66 (9-0 on paired questions, p = 0.004), ahead of JSON (23) and TOON (22), which declares its length.
     * Payloads that are not row tables keep the plain "Data:" label.
     */
    public static String layoutCounted(String instruction, String data, String question) {
        return layoutCounted(instruction, data, question, true);
    }

    /**
     * As {@link #layoutCounted(String, String, String)}; with numberRows, each row of a table of
     * {@link #NUMBER_ROWS_FROM} rows or more is numbered. On by default: in benchmark run 2 it helped small models
     * count (Qwen3.8 Flash +5.6 pts) and left larger ones unchanged, for 5-10% more input tokens.
     */
    public static String layoutCounted(String instruction, String data, String question, boolean numberRows) {
        int rows = tableRows(data);
        if (rows < 0) return layout(instruction, data, question);
        boolean hasInstruction = instruction != null && !instruction.isEmpty();
        String head = hasInstruction ? instruction + "\n\n" : "";
        if (numberRows && rows >= NUMBER_ROWS_FROM) {
            String[] lines = data.split("\n", -1);
            StringBuilder sb = new StringBuilder(data.length() + rows * 5).append(lines[0]);
            for (int i = 1; i < lines.length; i++) sb.append('\n').append(i).append(". ").append(lines[i]);
            data = sb.toString();
            head = (hasInstruction ? instruction + " " : "") + ROW_NUMBER_NOTE + "\n\n";
        }
        return head + "Data (" + rows + (rows == 1 ? " row" : " rows") + "):\n" + data + "\n\nQuestion: " + question;
    }

    /** Tables with at least this many rows are numbered (numberRows, on by default). */
    public static final int NUMBER_ROWS_FROM = 20;
    public static final String ROW_NUMBER_NOTE = "Rows are numbered 1., 2., ... to help counting; the numbers are not part of the data, and answers should not quote rows.";

    /** Data rows of a JDogo table payload (lines after the '@' header), or -1 when it is not a row table. */
    public static int tableRows(String data) {
        if (data == null || data.length() < 2 || data.charAt(0) != '@' || data.startsWith("@=")) return -1;
        int nl = data.indexOf('\n');
        if (nl < 0) return -1;
        int rows = 0;
        for (String line : data.substring(nl + 1).split("\n")) if (!line.isEmpty()) rows++;
        return rows;
    }

    public boolean savesTokens() {
        return netTokenSavings > 0;
    }
}
