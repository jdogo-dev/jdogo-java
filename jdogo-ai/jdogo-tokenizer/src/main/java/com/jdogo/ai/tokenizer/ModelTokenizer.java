package com.jdogo.ai.tokenizer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ModelTokenizer {

    // Regex pattern matching tokens similar to OpenAI cl100k / o200k regex:
    // 1) Contractions / letters
    // 2) Numbers up to 3 digits
    // 3) Punctuation / delimiters
    // 4) Whitespace sequences
    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "\\p{L}+|\\d{1,3}|[\\r\\n]+|\\s+|[^\\s\\p{L}\\d]+"
    );

    private ModelTokenizer() {}

    public static int countTokens(String text) {
        return countTokens(text, EncodingType.O200K_BASE);
    }

    public static int countTokens(String text, EncodingType encoding) {
        if (text == null || text.isEmpty()) return 0;

        if (encoding == EncodingType.HEURISTIC) {
            // Standard character-heuristic: ~4 characters per token
            return Math.max(1, (text.length() + 3) / 4);
        }

        Matcher matcher = TOKEN_PATTERN.matcher(text);
        int tokens = 0;
        while (matcher.find()) {
            tokens++;
        }
        return Math.max(1, tokens);
    }
}
