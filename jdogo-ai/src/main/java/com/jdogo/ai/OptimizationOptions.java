package com.jdogo.ai;

import com.jdogo.ai.tokenizer.EncodingType;

@com.jdogo.api.Beta
public class OptimizationOptions {
    private final String model;
    private final OptimizationMode mode;
    private final OptimizationObjective objective;
    private final OptimizationPolicy policy;
    private final boolean lossless;
    private final boolean includeFormatInstructions;
    private final int tokenBudget;
    private final EncodingType encodingType;
    private final String question;
    private final boolean plainCsv;
    private final boolean numberRows;
    private final boolean groundCounts;
    private final String idColumn;
    private final int groundMaxRows;

    private OptimizationOptions(Builder builder) {
        this.model = builder.model;
        this.mode = builder.mode;
        this.objective = builder.objective;
        this.policy = builder.policy;
        this.lossless = builder.lossless;
        this.includeFormatInstructions = builder.includeFormatInstructions;
        this.tokenBudget = builder.tokenBudget;
        this.encodingType = builder.encodingType;
        this.question = builder.question;
        this.plainCsv = builder.plainCsv;
        this.numberRows = builder.numberRows;
        this.groundCounts = builder.groundCounts;
        this.idColumn = builder.idColumn;
        this.groundMaxRows = builder.groundMaxRows;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String model() { return model; }
    public OptimizationMode mode() { return mode; }
    public OptimizationObjective objective() { return objective; }
    public OptimizationPolicy policy() { return policy; }
    public boolean lossless() { return lossless; }
    public boolean includeFormatInstructions() { return includeFormatInstructions; }
    public int tokenBudget() { return tokenBudget; }
    public EncodingType encodingType() { return encodingType; }
    /** The question the payload will be asked with, when known; columns it quotes are kept verbatim. */
    public String question() { return question; }

    /**
     * AUTO only: when the chosen table uses no JDogo feature (no affixes, constants, nulls, empty
     * cells, quoting or nesting), send it as plain CSV without the '@' and without an instruction.
     * Off by default until live runs confirm plain CSV is read as accurately as the instructed table.
     */
    public boolean plainCsv() { return plainCsv; }
    /** Number the rows of tables of 20+ rows in prompts (on by default; helps small models count, 5-10% more tokens). */
    public boolean numberRows() { return numberRows; }
    public boolean groundCounts() { return groundCounts; }
    public String idColumn() { return idColumn; }
    public int groundMaxRows() { return groundMaxRows; }

    public static final class Builder {
        private String model = "gpt-4o";
        private OptimizationMode mode = OptimizationMode.AUTO;
        private OptimizationObjective objective = OptimizationObjective.BALANCED;
        private OptimizationPolicy policy = OptimizationPolicy.ACCURACY_FIRST;
        private boolean lossless = true;
        private boolean includeFormatInstructions = true;
        private int tokenBudget = -1;
        private EncodingType encodingType = EncodingType.O200K_BASE;
        private String question;
        private boolean plainCsv;
        private boolean numberRows = true;
        private boolean groundCounts = false;
        private String idColumn = null;
        private int groundMaxRows = 200;

        public Builder groundCounts(boolean groundCounts) {
            this.groundCounts = groundCounts;
            return this;
        }

        public Builder idColumn(String idColumn) {
            this.idColumn = idColumn;
            return this;
        }

        public Builder groundMaxRows(int groundMaxRows) {
            this.groundMaxRows = groundMaxRows;
            return this;
        }

        public Builder numberRows(boolean numberRows) {
            this.numberRows = numberRows;
            return this;
        }

        public Builder plainCsv(boolean plainCsv) {
            this.plainCsv = plainCsv;
            return this;
        }

        public Builder question(String question) {
            this.question = question;
            return this;
        }

        public Builder policy(OptimizationPolicy policy) {
            this.policy = policy != null ? policy : OptimizationPolicy.ACCURACY_FIRST;
            return this;
        }

        public Builder model(String model) {
            this.model = model;
            return this;
        }

        public Builder mode(OptimizationMode mode) {
            this.mode = mode != null ? mode : OptimizationMode.AUTO;
            return this;
        }

        public Builder objective(OptimizationObjective objective) {
            this.objective = objective != null ? objective : OptimizationObjective.BALANCED;
            return this;
        }

        public Builder lossless(boolean lossless) {
            this.lossless = lossless;
            return this;
        }

        public Builder includeFormatInstructions(boolean include) {
            this.includeFormatInstructions = include;
            return this;
        }

        public Builder tokenBudget(int budget) {
            this.tokenBudget = budget;
            return this;
        }

        public Builder encodingType(EncodingType encodingType) {
            this.encodingType = encodingType;
            return this;
        }

        public OptimizationOptions build() {
            return new OptimizationOptions(this);
        }
    }
}
