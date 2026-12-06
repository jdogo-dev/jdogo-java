package com.jdogo.mcp.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Spec 2.4 rule 3.7: what the Python-literal reader accepts, and everything it leaves alone. */
class PythonLiteralTest {

    @Test
    void readsWhatPythonsStrWrites() {
        assertThat(PythonLiteral.toJson("[{'id': 1, 'ok': True, 'no': False, 'gone': None}]"))
                .isEqualTo("[{\"id\":1,\"ok\":true,\"no\":false,\"gone\":null}]");
        assertThat(PythonLiteral.toJson("{'a': [1, -2, 0.5, 1e+16, 1.5e-07, -0.0], 'b': {}}"))
                .isEqualTo("{\"a\":[1,-2,0.5,1e+16,1.5e-07,-0.0],\"b\":{}}");
        assertThat(PythonLiteral.toJson("[\"O'Brien\", 'say \"hi\"']")).isEqualTo("[\"O'Brien\",\"say \\\"hi\\\"\"]");
        assertThat(PythonLiteral.toJson("['Z\\xfcrich', '\\u20ac', '\\U0001f600', 'a\\tb\\nc\\\\d\\'e']"))
                .isEqualTo("[\"Zürich\",\"€\",\"😀\",\"a\\u0009b\\u000ac\\\\d'e\"]");
        assertThat(PythonLiteral.toJson("[123456789012345678901234567890]")).isEqualTo("[123456789012345678901234567890]");
        assertThat(PythonLiteral.toJson("[\n  {'a': 1},\n  {'a': 2}\n]")).isEqualTo("[{\"a\":1},{\"a\":2}]"); // pprint layout
    }

    @Test
    void leavesEverythingElse() {
        String[] refused = {
            "[(1, 2)]", "[{1, 2}]", "{1: 'a'}", "{(1, 2): 'a'}", "[b'raw']", "[r'raw']", "[u'text']", "[f'x']",
            "[Decimal('1.5')]", "[datetime.date(2026, 12, 6)]", "[nan]", "[inf]", "[-inf]", "[1j]", "[1_000]", "[01]",
            "[1.]", "[.5]", "[+1]", "[- 1]", "[1, 2,]", "{'a': 1,}", "['a' 'b']", "['\\a']", "['\\0']", "['\\N{DASH}']",
            "['\\ud800']", "['\\U00110000']", "['line\nbreak']", "[True, true]", "[Nonesuch]", "[1] tail", "'top-level string'",
            "42", "", "[", "[1, [2, [3]]", "[{'a': 1}] [{'b': 2}]",
        };
        for (String s : refused) {
            assertThat(PythonLiteral.toJson(s)).as(s).isNull();
        }
    }

    @Test
    void depthIsBounded() {
        assertThat(PythonLiteral.toJson("[".repeat(64) + "]".repeat(64))).isNotNull();
        assertThat(PythonLiteral.toJson("[".repeat(70) + "]".repeat(70))).isNull();
    }
}
