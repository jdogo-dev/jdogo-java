package com.jdogo.ai.tokenizer;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

public class ModelTokenizerTest {

    @Test
    public void testTokenCount() {
        int count1 = ModelTokenizer.countTokens("Hello, world!");
        assertTrue(count1 >= 2);

        int count2 = ModelTokenizer.countTokens("@id,name,active\n101|Alice|true\n102|Bob|false");
        assertTrue(count2 > 5);

        int zero = ModelTokenizer.countTokens("");
        assertEquals(0, zero);
    }
}
