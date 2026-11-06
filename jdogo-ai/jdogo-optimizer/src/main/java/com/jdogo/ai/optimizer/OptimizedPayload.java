package com.jdogo.ai.optimizer;

import com.jdogo.api.FormatMode;

public record OptimizedPayload(
        String content,
        FormatMode format,
        int tokenCount,
        int baselineTokenCount,
        int byteSize,
        int baselineByteSize,
        double tokenReductionPercent,
        double byteReductionPercent,
        String explanation
) {
    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String content;
        private FormatMode format;
        private int tokenCount;
        private int baselineTokenCount;
        private int byteSize;
        private int baselineByteSize;
        private double tokenReductionPercent;
        private double byteReductionPercent;
        private String explanation;

        public Builder content(String content) {
            this.content = content;
            return this;
        }

        public Builder format(FormatMode format) {
            this.format = format;
            return this;
        }

        public Builder tokenCount(int tokenCount) {
            this.tokenCount = tokenCount;
            return this;
        }

        public Builder baselineTokenCount(int baselineTokenCount) {
            this.baselineTokenCount = baselineTokenCount;
            return this;
        }

        public Builder byteSize(int byteSize) {
            this.byteSize = byteSize;
            return this;
        }

        public Builder baselineByteSize(int baselineByteSize) {
            this.baselineByteSize = baselineByteSize;
            return this;
        }

        public Builder tokenReductionPercent(double tokenReductionPercent) {
            this.tokenReductionPercent = tokenReductionPercent;
            return this;
        }

        public Builder byteReductionPercent(double byteReductionPercent) {
            this.byteReductionPercent = byteReductionPercent;
            return this;
        }

        public Builder explanation(String explanation) {
            this.explanation = explanation;
            return this;
        }

        public OptimizedPayload build() {
            return new OptimizedPayload(
                    content, format, tokenCount, baselineTokenCount,
                    byteSize, baselineByteSize, tokenReductionPercent,
                    byteReductionPercent, explanation
            );
        }
    }
}
