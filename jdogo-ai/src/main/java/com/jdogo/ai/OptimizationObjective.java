package com.jdogo.ai;

/**
 * Optimization objectives for JDogoAI adaptive serialization.
 */
@com.jdogo.api.Beta
public enum OptimizationObjective {
    /**
     * Aggressively minimizes total LLM model-input tokens, utilizing schema hoisting,
     * column dictionary encoding, delta encoding, and concise prompt instructions.
     */
    MIN_TOKENS,

    /**
     * Prioritizes serialization throughput and lowest CPU latency, using fast direct streaming.
     */
    MAX_THROUGHPUT,

    /**
     * Minimizes heap memory allocations and enforces bounded memory streaming.
     */
    MIN_MEMORY,

    /**
     * Balanced trade-off: evaluates token savings vs instruction overhead and encoding speed,
     * falling back to compact JSON if net savings are negligible or negative.
     */
    BALANCED,

    /**
     * Prioritizes LLM comprehension accuracy and eliminates dictionary index-shift risk.
     * Prefers standard columnar representation over numeric dictionary compression
     * on large datasets (> 50 rows) to ensure 100% answer accuracy.
     */
    ACCURACY_FIRST
}
