package com.jdogo.ai.tokenizer;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

public class ModelTokenizerTest {

    @Test
    public void testTokenCount() {
        int count1 = ModelTokenizer.countTokens("Hello, world!");
        assertEquals(4, count1); // In o200k: ["Hello", ",", " world", "!"]

        int count2 = ModelTokenizer.countTokens("@id,name,active\n101|Alice|true\n102|Bob|false");
        assertTrue(count2 >= 10);

        int zero = ModelTokenizer.countTokens("");
        assertEquals(0, zero);
    }

    @Test
    public void testDifferentEncodings() {
        String sample = "System prompt: summarize database rows efficiently.";
        TokenCountResult o200k = ModelTokenizer.countTokensDetailed(sample, EncodingType.O200K_BASE);
        TokenCountResult cl100k = ModelTokenizer.countTokensDetailed(sample, EncodingType.CL100K_BASE);
        TokenCountResult claude = ModelTokenizer.countTokensDetailed(sample, EncodingType.CLAUDE_ESTIMATE);
        TokenCountResult heuristic = ModelTokenizer.countTokensDetailed(sample, EncodingType.HEURISTIC);

        assertEquals(MeasurementMethod.EXACT_BPE, o200k.method());
        assertEquals(MeasurementMethod.EXACT_BPE, cl100k.method());
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, claude.method());
        assertEquals(MeasurementMethod.HEURISTIC, heuristic.method());

        assertTrue(o200k.tokenCount() > 0);
        assertTrue(cl100k.tokenCount() > 0);
        assertTrue(claude.tokenCount() > 0);
        assertTrue(heuristic.tokenCount() > 0);
    }

    @Test
    public void testModelMapping() {
        String text = "SELECT id, name FROM users WHERE active = true";
        TokenCountResult gpt4o = ModelTokenizer.countTokensForModel(text, "gpt-4o");
        TokenCountResult gpt4 = ModelTokenizer.countTokensForModel(text, "gpt-4-turbo");
        TokenCountResult claude = ModelTokenizer.countTokensForModel(text, "claude-3-5-sonnet");

        assertEquals(MeasurementMethod.EXACT_BPE, gpt4o.method());
        assertEquals(MeasurementMethod.EXACT_BPE, gpt4.method());
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, claude.method());
    }
}
