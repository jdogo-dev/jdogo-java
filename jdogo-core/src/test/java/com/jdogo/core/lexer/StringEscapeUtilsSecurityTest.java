package com.jdogo.core.lexer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StringEscapeUtilsSecurityTest {

    @Test
    @DisplayName("Handles empty and null strings safely")
    void testNullAndEmpty() {
        assertThat(StringEscapeUtils.escape(null)).isNull();
        assertThat(StringEscapeUtils.escape("")).isEqualTo("");
        assertThat(StringEscapeUtils.unescape(null)).isNull();
        assertThat(StringEscapeUtils.unescape("")).isEqualTo("");
    }

    @Test
    @DisplayName("Escapes and unescapes all control and special characters")
    void testSpecialChars() {
        String original = "Hello | World \n Newline \t Tab \\ Backslash \r Carriage \" Quotes";
        String escaped = StringEscapeUtils.escape(original);
        String unescaped = StringEscapeUtils.unescape(escaped);
        assertThat(unescaped).isEqualTo(original);
    }

    @Test
    @DisplayName("Handles potential injection delimiters without corruption")
    void testDelimitersInjection() {
        String attack = "Alice|Admin|true\nBob|Hacker|false";
        String escaped = StringEscapeUtils.escape(attack);
        assertThat(escaped).doesNotContain("\n").contains("\\n");
        assertThat(escaped).contains("\\|");
        String restored = StringEscapeUtils.unescape(escaped);
        assertThat(restored).isEqualTo(attack);
    }

    @Test
    @DisplayName("Handles unicode characters safely")
    void testUnicode() {
        String unicodeStr = "🚀 JDogo 2.0 日本語 漢字 العربية עברית";
        String escaped = StringEscapeUtils.escape(unicodeStr);
        String restored = StringEscapeUtils.unescape(escaped);
        assertThat(restored).isEqualTo(unicodeStr);
    }
}
