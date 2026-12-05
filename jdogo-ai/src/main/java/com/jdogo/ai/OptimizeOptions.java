package com.jdogo.ai;

import com.jdogo.ai.optimizer.JDogoOptimizer;
import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.api.FormatMode;

import java.util.List;

/**
 * Options for {@link JDogoAI#optimize(Object, OptimizeOptions)}.
 *
 * <pre>{@code
 * JDogoAI.optimize(rows, OptimizeOptions.builder().tokenBudget(4_000).build());
 * }</pre>
 *
 * @param formats     formats to measure; the default is JDogo ({@link FormatMode#COMPACT}) and JSON. Add
 *                    {@link FormatMode#TYPED} to also measure typed text.
 * @param encoding    the tokenizer that counts ({@link EncodingType#O200K_BASE} by default)
 * @param tokenBudget a token budget reported in the receipt ({@code budgetTokens}, {@code overBudget}); -1 for none
 */
public record OptimizeOptions(List<FormatMode> formats, EncodingType encoding, int tokenBudget) {

    /** JDogo and JSON, o200k, no budget. */
    public static final OptimizeOptions DEFAULT = builder().build();

    public OptimizeOptions {
        formats = formats == null || formats.isEmpty() ? List.of(FormatMode.COMPACT, FormatMode.JSON) : List.copyOf(formats);
        if (encoding == null) encoding = EncodingType.O200K_BASE;
    }

    public static Builder builder() {
        return new Builder();
    }

    JDogoOptimizer toOptimizer() {
        return JDogoOptimizer.builder()
                .formats(formats.toArray(new FormatMode[0]))
                .encoding(encoding)
                .tokenBudget(tokenBudget)
                .build();
    }

    public static final class Builder {
        private List<FormatMode> formats;
        private EncodingType encoding;
        private int tokenBudget = -1;

        public Builder formats(FormatMode... formats) {
            this.formats = List.of(formats);
            return this;
        }

        public Builder encoding(EncodingType encoding) {
            this.encoding = encoding;
            return this;
        }

        public Builder tokenBudget(int tokenBudget) {
            this.tokenBudget = tokenBudget;
            return this;
        }

        public OptimizeOptions build() {
            return new OptimizeOptions(formats, encoding, tokenBudget);
        }
    }
}
