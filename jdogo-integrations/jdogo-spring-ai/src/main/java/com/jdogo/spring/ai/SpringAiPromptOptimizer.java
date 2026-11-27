package com.jdogo.spring.ai;

import com.jdogo.ai.optimizer.JDogoOptimizer;
import com.jdogo.ai.optimizer.OptimizedPayload;
import com.jdogo.api.FormatMode;
import com.jdogo.api.OptimizationStrategy;

public class SpringAiPromptOptimizer {

    private final JDogoOptimizer optimizer;
    private final boolean includeFormatPreamble;

    public SpringAiPromptOptimizer() {
        this(JDogoOptimizer.builder().strategy(OptimizationStrategy.MINIMUM_TOKENS).build(), true);
    }

    public SpringAiPromptOptimizer(JDogoOptimizer optimizer, boolean includeFormatPreamble) {
        this.optimizer = optimizer;
        this.includeFormatPreamble = includeFormatPreamble;
    }

    public String optimizeContextForPrompt(Object structuredData) {
        if (structuredData == null) return "";
        OptimizedPayload payload = optimizer.optimize(structuredData);

        StringBuilder sb = new StringBuilder();
        if (includeFormatPreamble) {
            if (payload.format() == FormatMode.COMPACT) {
                sb.append("[Data format: JDogo. A line starting with @ names the fields; each line after it is one row of values, in that order.]\n");
            } else if (payload.format() == FormatMode.TOON) {
                sb.append("[Data Format: TOON ([count]{fields}:\\nrow)]\n");
            }
        }
        sb.append(payload.content());
        return sb.toString();
    }

    public OptimizedPayload getOptimizationStats(Object structuredData) {
        return optimizer.optimize(structuredData);
    }
}
