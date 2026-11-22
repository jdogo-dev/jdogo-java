package com.jdogo.ai;

/**
 * Serialization modes for JDogoAI.
 */
public enum OptimizationMode {
    /**
     * Adaptively evaluates candidate representations (Compact JSON, JDogo Standard,
     * JDogo Dictionary, JDogo Delta/Numeric) according to the requested
     * OptimizationObjective and returns the winning encoding.
     */
    AUTO,

    /**
     * Forces standard JDogo schema-hoisted tabular representation.
     */
    FORCE_JDOGO,

    /**
     * Forces standard JDogo tabular representation without dictionary/delta.
     */
    FORCE_JDOGO_STANDARD,

    /**
     * Forces legible JDogo tabular representation (constants, snapped prefixes, snapped suffixes; no dictionary/deltas/dittos).
     */
    FORCE_JDOGO_LEGIBLE,

    /**
     * Forces column dictionary encoding for low-cardinality values.
     */
    FORCE_JDOGO_DICTIONARY,

    /**
     * Forces numeric delta encoding for sequential numerical columns.
     */
    FORCE_JDOGO_NUMERIC,

    /**
     * Forces minified compact JSON.
     */
    FORCE_JSON,

    /**
     * Optional benchmark/comparison adapter for TOON.
     */
    FORCE_TOON
}
