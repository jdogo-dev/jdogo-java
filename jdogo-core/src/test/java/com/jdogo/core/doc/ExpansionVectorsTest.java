package com.jdogo.core.doc;

import com.jdogo.JDogo;
import com.jdogo.api.exception.SecurityLimitExceededException;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Spec 2.3.2 section 8, the expansion limit (expansion_vectors.json), and the limits of JDogo.decode and the stream reader. */
class ExpansionVectorsTest {

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> cases() throws Exception {
        Map<String, Object> v = (Map<String, Object>) DocCodec.decode(Files.readString(Path.of("../spec/fixtures/expansion_vectors.json")));
        return (List<Map<String, Object>>) v.get("cases");
    }

    @SuppressWarnings("unchecked")
    private static String textOf(Map<String, Object> c) {
        String text = (String) c.get("text");
        Map<String, Object> rep = (Map<String, Object>) c.get("repeat");
        return rep == null ? text : text + ("\n" + rep.get("line")).repeat(((Number) rep.get("count")).intValue());
    }

    @SuppressWarnings("unchecked")
    private static long limitOf(Map<String, Object> c) {
        Map<String, Object> o = (Map<String, Object>) c.get("options");
        return o == null ? DocCursor.DEFAULT_MAX_EXPANSION : ((Number) o.get("maxExpansion")).longValue();
    }

    @Test
    void everyCaseInTheSharedVectors() throws Exception {
        List<Map<String, Object>> cases = cases();
        assertThat(cases).hasSizeGreaterThanOrEqualTo(30);
        for (Map<String, Object> c : cases) {
            String name = (String) c.get("name"), text = textOf(c);
            long limit = limitOf(c);
            if (c.containsKey("expected")) {
                assertThat(DocCodec.decode(text, 64, 100_000, limit)).as(name).isEqualTo(c.get("expected"));
                assertThat(JDogo.decode(text, JDogo.DecodeOptions.DEFAULT.withMaxExpansion(limit))).as(name).isEqualTo(c.get("expected"));
            } else {
                assertThatThrownBy(() -> DocCodec.decode(text, 64, 100_000, limit)).as(name)
                        .isInstanceOf(DocLimitException.class).hasMessageContaining("expansion");
                assertThatThrownBy(() -> JDogo.decode(text, JDogo.DecodeOptions.DEFAULT.withMaxExpansion(limit))).as(name)
                        .isInstanceOf(SecurityLimitExceededException.class);
            }
        }
    }

    @Test
    void raisingTheLimitReadsTheDocument() throws Exception {
        Map<String, Object> bomb = cases().stream().filter(c -> c.get("name").equals("constant_bomb_default_limit")).findFirst().orElseThrow();
        assertThat((List<?>) JDogo.decode(textOf(bomb), JDogo.DecodeOptions.DEFAULT.withMaxExpansion(60_000_000))).hasSize(50_001);
    }

    @Test
    void publicDecodeTakesTheCollectionLimit() {
        String text = "@a" + "\n1".repeat(150_000);
        assertThatThrownBy(() -> JDogo.decode(text)).isInstanceOf(SecurityLimitExceededException.class);
        assertThat((List<?>) JDogo.decode(text, JDogo.DecodeOptions.DEFAULT.withMaxCollection(200_000))).hasSize(150_000);
        assertThatThrownBy(() -> JDogo.decode("[[[1]]]", JDogo.DecodeOptions.DEFAULT.withMaxDepth(2)))
                .isInstanceOf(SecurityLimitExceededException.class);
    }

    @Test
    void streamReaderReadsAnyNumberOfRowsAndCountsPerRow() throws Exception {
        String text = "@b,a=" + "x".repeat(1000) + "\n1".repeat(200_000);
        long n = 0;
        try (JDogoStreamReader r = new JDogoStreamReader(new StringReader(text))) {
            for (Map<String, Object> ignored : r) n++;
        }
        assertThat(n).isEqualTo(200_000);
        assertThatThrownBy(() -> {
            try (JDogoStreamReader r = new JDogoStreamReader(new StringReader(text), 64, Integer.MAX_VALUE, 999L)) {
                r.iterator().next();
            }
        }).isInstanceOf(DocLimitException.class);
        assertThatThrownBy(() -> {
            try (JDogoStreamReader r = new JDogoStreamReader(new StringReader("@a\n1\n2\n3"), 64, 2)) {
                for (Map<String, Object> ignored : r) { }
            }
        }).isInstanceOf(DocLimitException.class);
    }
}
