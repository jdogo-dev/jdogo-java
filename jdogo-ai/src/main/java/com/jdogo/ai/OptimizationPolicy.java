package com.jdogo.ai;

/**
 * Policy governing the balance between compression depth and LLM comprehension reliability.
 */
@com.jdogo.api.Beta
public enum OptimizationPolicy {
    /**
     * Prioritizes model comprehension accuracy and eliminates dictionary index-shift risk.
     * Prefers Standard Columnar JDogo when table size > 50 rows, delivering ~30% token savings
     * with 100% answer accuracy parity with JSON.
     */
    ACCURACY_FIRST,

    /**
     * Aggressively applies dictionary and prefix hoisting for maximum token reduction (~50% savings).
     * Recommended for small-to-medium tables (<= 50 rows) or when models are specifically fine-tuned.
     */
    COMPRESSION_FIRST,

    /**
     * Automatically balances accuracy and token savings based on estimated row count and cardinality.
     */
    BALANCED
}
