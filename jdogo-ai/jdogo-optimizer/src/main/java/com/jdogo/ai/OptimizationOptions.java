package com.jdogo.ai;

import com.jdogo.ai.tokenizer.EncodingType;

public class OptimizationOptions {
    private final String model;
    private final OptimizationMode mode;
    private final boolean includeFormatInstructions;
    private final int tokenBudget;
    private final EncodingType encodingType;

    private OptimizationOptions(Builder builder) {
        this.model = builder.model;
        this.mode = builder.mode;
        this.includeFormatInstructions = builder.includeFormatInstructions;
        this.tokenBudget = builder.tokenBudget;
        this.encodingType = builder.encodingType;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String model() { return model; }
    public OptimizationMode mode() { return mode; }
    public boolean includeFormatInstructions() { return includeFormatInstructions; }
    public int tokenBudget() { return tokenBudget; }
    public EncodingType encodingType() { return encodingType; }

    public static final class Builder {
        private String model = "gpt-4o";
        private OptimizationMode mode = OptimizationMode.AUTO;
        private boolean includeFormatInstructions = true;
        private int tokenBudget = -1;
        private EncodingType encodingType = EncodingType.O200K_BASE;

        public Builder model(String model) {
            this.model = model;
            return this;
        }

        public Builder mode(OptimizationMode mode) {
            this.mode = mode != null ? mode : OptimizationMode.AUTO;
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
