package com.jdogo.spring.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.jdogo.ai.optimizer.OptimizedPayload;

public class SpringAiPromptOptimizerTest {

    public record SearchResult(String title, String url, float score) {}

    @Test
    public void testOptimizeContextForPrompt() {
        SpringAiPromptOptimizer optimizer = new SpringAiPromptOptimizer();

        List<SearchResult> results = List.of(
                new SearchResult("Spring AI Docs", "https://docs.spring.io/ai", 0.95f),
                new SearchResult("JDogo GitHub", "https://github.com/khaledmos3ad/jdogo", 0.98f)
        );

        String promptContext = optimizer.optimizeContextForPrompt(results);
        assertNotNull(promptContext);
        assertTrue(promptContext.contains("JDogo"));

        OptimizedPayload stats = optimizer.getOptimizationStats(results);
        assertTrue(stats.tokenCount() > 0);
        assertTrue(stats.byteSize() > 0);
    }
}
