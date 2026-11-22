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

    @Test
    public void testTenProviderLatestModelMappings() {
        String text = "@id,tx_id,account_from,account_to,amount,status\n1|TX_1001|ACC_1|ACC_8|100.50|SETTLED\n";

        // 1. OpenAI (GPT-6.2 Astra / Sol)
        TokenCountResult gpt6 = ModelTokenizer.countTokensForModel(text, "openai/gpt-6.2-sol");
        assertEquals(MeasurementMethod.EXACT_BPE, gpt6.method());
        assertTrue(gpt6.tokenCount() > 0);

        // 2. Anthropic (Claude Fable 5.2 / Haiku 5.5)
        TokenCountResult fable = ModelTokenizer.countTokensForModel(text, "anthropic/claude-fable-5.2");
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, fable.method());
        assertTrue(fable.tokenCount() > 0);

        // 3. Google (Gemini 4 Neon / Hydrogen)
        TokenCountResult gemini4 = ModelTokenizer.countTokensForModel(text, "google/gemini-4-neon");
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, gemini4.method());
        assertTrue(gemini4.tokenCount() > 0);

        // 4. DeepSeek (DeepSeek V4.1 Flash)
        TokenCountResult deepseek = ModelTokenizer.countTokensForModel(text, "deepseek/deepseek-v4.1-flash");
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, deepseek.method());
        assertTrue(deepseek.tokenCount() > 0);

        // 5. Z.ai (GLM 5.3 FlashX / Prime)
        TokenCountResult glm = ModelTokenizer.countTokensForModel(text, "z-ai/glm-5.3-prime");
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, glm.method());
        assertTrue(glm.tokenCount() > 0);

        // 6. Qwen (Qwen4 Max / 3.8 Omni)
        TokenCountResult qwen = ModelTokenizer.countTokensForModel(text, "qwen/qwen4-max");
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, qwen.method());
        assertTrue(qwen.tokenCount() > 0);

        // 7. Mistral AI (Pixtral Large / Mistral Large 4)
        TokenCountResult mistral = ModelTokenizer.countTokensForModel(text, "mistralai/mistral-large-4-0");
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, mistral.method());
        assertTrue(mistral.tokenCount() > 0);

        // 8. xAI (Grok 4.7 / 4.6)
        TokenCountResult grok = ModelTokenizer.countTokensForModel(text, "x-ai/grok-4.7");
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, grok.method());
        assertTrue(grok.tokenCount() > 0);

        // 9. Moonshot AI (Kimi K3.1 Pro)
        TokenCountResult kimi = ModelTokenizer.countTokensForModel(text, "moonshotai/kimi-k3.1-pro");
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, kimi.method());
        assertTrue(kimi.tokenCount() > 0);

        // 10. Meta (Llama 4 Maverick / Scout)
        TokenCountResult llama = ModelTokenizer.countTokensForModel(text, "meta-llama/llama-4-maverick");
        assertEquals(MeasurementMethod.PROVIDER_ESTIMATE, llama.method());
        assertTrue(llama.tokenCount() > 0);
    }
}
