package com.jdogo.mcp;

import com.jdogo.ai.optimizer.JDogoOptimizer;
import com.jdogo.ai.optimizer.OptimizedPayload;
import com.jdogo.api.FormatMode;
import com.jdogo.api.OptimizationStrategy;

import java.util.*;

public class McpToolOptimizer {

    private final JDogoOptimizer optimizer;
    private final boolean enabled;

    public McpToolOptimizer() {
        this(JDogoOptimizer.builder().strategy(OptimizationStrategy.MINIMUM_TOKENS).build(), true);
    }

    public McpToolOptimizer(JDogoOptimizer optimizer, boolean enabled) {
        this.optimizer = optimizer;
        this.enabled = enabled;
    }

    public McpToolResponse optimize(Object toolResultData, Map<String, Object> toolMetadata) {
        if (!enabled || toolResultData == null) {
            String text = (toolResultData != null) ? toolResultData.toString() : "null";
            return new McpToolResponse(List.of(McpContent.text(text)), false, toolMetadata);
        }

        OptimizedPayload payload = optimizer.optimize(toolResultData);

        Map<String, Object> metadata = new LinkedHashMap<>();
        if (toolMetadata != null) {
            metadata.putAll(toolMetadata);
        }
        metadata.put("jdogo_optimized", true);
        metadata.put("jdogo_format", payload.format().name());
        metadata.put("jdogo_token_count", payload.tokenCount());
        metadata.put("jdogo_token_reduction_pct", String.format(Locale.US, "%.1f%%", payload.tokenReductionPercent()));

        String text = payload.content();
        return new McpToolResponse(List.of(McpContent.text(text)), false, metadata);
    }
}
