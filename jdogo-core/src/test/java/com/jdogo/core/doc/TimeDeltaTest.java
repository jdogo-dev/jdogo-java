package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Spec 2.2 {@code +t} / {@code +t3}: canonical UTC timestamps stored as differences, opt-in. */
class TimeDeltaTest {

    private static final DocCodec.EncodeOptions TIME = new DocCodec.EncodeOptions(true);
    private static final DateTimeFormatter MS = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter S = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static String enc(Object v) {
        return DocCodec.encode(v, TIME);
    }

    @Test
    void defaultOutputIsUnchanged() {
        List<Object> rows = new ArrayList<>();
        for (int i = 0; i < 5; i++) rows.add(row("id", i, "ts", "2026-11-01T08:0" + i + ":00Z"));
        assertThat(DocCodec.encode(rows)).doesNotContain("+t");
        assertThat(DocCodec.encode(rows, DocCodec.EncodeOptions.DEFAULT)).isEqualTo(DocCodec.encode(rows));
    }

    @Test
    void exactDocuments() {
        List<Object> rows = List.of(row("k", 1, "ts", "2026-11-01T08:05:51Z"), row("k", 2, "ts", "2026-11-01T08:09:50Z"));
        assertThat(enc(rows)).isEqualTo("@k,ts+t\n1,1793520351\n2,239");
        assertThat(DocCodec.decode(enc(rows))).isEqualTo(rows);
        List<Object> ms = List.of(row("t", "1970-01-01T00:00:00.000Z"), row("t", "1970-01-01T00:00:01.500Z"));
        assertThat(enc(ms)).isEqualTo("@t+t3\n0\n1500");
        assertThat(DocCodec.decode(enc(ms))).isEqualTo(ms);
    }

    @Test
    void valuesAreUnixTimeAcrossTheWholeRange() {
        long lo = Instant.parse("0001-01-01T00:00:00Z").toEpochMilli();
        long hi = Instant.parse("9999-12-31T23:59:59.999Z").toEpochMilli();
        Random rnd = new Random(1);
        List<Long> samples = new ArrayList<>(List.of(lo, hi, 0L, -1L));
        for (int i = 0; i < 20000; i++) samples.add(lo + (long) (rnd.nextDouble() * (hi - lo)));
        for (long ms : samples) {
            Instant at = Instant.ofEpochMilli(ms);
            long secs = Math.floorDiv(ms, 1000L);
            assertThat(DocTime.parse(MS.format(at))).containsExactly(3, ms);
            assertThat(DocTime.parse(S.format(at))).containsExactly(0, secs);
            assertThat(DocTime.format(3, ms)).isEqualTo(MS.format(at));
            assertThat(DocTime.format(0, secs)).isEqualTo(S.format(at));
        }
    }

    @Test
    void randomTablesRoundTrip() {
        Random rnd = new Random(7);
        for (boolean millis : new boolean[]{false, true}) {
            for (int k = 0; k < 200; k++) {
                long t = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
                List<Object> rows = new ArrayList<>();
                int n = 2 + rnd.nextInt(150); // past the 64-row sample the Java writer decides from
                for (int i = 0; i < n; i++) {
                    t += -1_000_000_000L + (long) (rnd.nextDouble() * 11_000_000_000L);
                    String note = new String[]{"a", "b, c", null}[rnd.nextInt(3)];
                    rows.add(row("i", i, "at", (millis ? MS : S).format(Instant.ofEpochMilli(t)), "note", note));
                }
                String doc = enc(rows);
                assertThat(doc.lines().findFirst().orElseThrow()).contains(millis ? "at+t3" : "at+t");
                assertThat(DocCodec.decode(doc)).isEqualTo(rows);
            }
        }
    }

    @Test
    void aLaterRowThatIsNotATimestampKeepsTheColumnAsText() {
        // Java chooses column forms from the first 64 rows, then checks the rest.
        for (Object bad : new Object[]{"2026-02-30T00:00:00Z", "2026-01-01T00:00:00.000Z", null, 5}) {
            List<Object> rows = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                rows.add(row("i", i, "at", i == 80 ? bad : S.format(Instant.ofEpochSecond(1_790_000_000L + i * 61L))));
            }
            String doc = enc(rows);
            assertThat(doc).doesNotContain("+t");
            assertThat(DocCodec.decode(doc)).isEqualTo(rows);
        }
    }

    @Test
    void keyedMapsAndListsOfObjects() {
        Map<String, Object> v = row("u1", row("seen", "2026-01-01T00:00:00Z", "n", 1), "u2", row("seen", "2026-01-01T00:01:00Z", "n", 2));
        assertThat(enc(v)).startsWith("@{}seen+t");
        assertThat(DocCodec.decode(enc(v))).isEqualTo(v);
        List<Object> orders = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            List<Object> events = new ArrayList<>();
            for (int j = 0; j < 3; j++) events.add(row("at", "2026-01-0" + (i + 1) + "T10:00:0" + j + "Z", "n", j));
            orders.add(row("id", i, "events", events));
        }
        assertThat(enc(orders)).contains("at+t");
        assertThat(DocCodec.decode(enc(orders))).isEqualTo(orders);
    }

    @Test
    void nonCanonicalValuesKeepTheColumnAsText() {
        for (String bad : List.of("2026-02-29T00:00:00Z", "2026-11-31T00:00:00Z", "2026-11-01T24:00:00Z",
                "2016-12-31T23:59:60Z", "0000-01-01T00:00:00Z", "2026-11-01T08:05:51z", "2026-11-01T08:05:51+00:00",
                "2026-11-01 08:05:51Z", "2026-11-01T08:05:51.12Z", "2026-11-01T08:05:51.123456Z", "２026-11-01T08:05:51Z")) {
            List<Object> rows = List.of(row("ts", "2026-01-01T00:00:00Z"), row("ts", bad), row("ts", "2026-01-02T00:00:00Z"));
            assertThat(enc(rows)).as(bad).doesNotContain("+t");
            assertThat(DocCodec.decode(enc(rows))).isEqualTo(rows);
        }
    }

    @Test
    void readersAcceptAnAbsentCellAndRejectBadColumns() {
        assertThat(DocCodec.decode("@k,ts+t\n1,100\n2,\n3,1")).isEqualTo(List.of(
                row("k", 1, "ts", "1970-01-01T00:01:40Z"), row("k", 2), row("k", 3, "ts", "1970-01-01T00:01:41Z")));
        for (String doc : List.of("@ts+t\n253402300800", "@ts+t\n-62135596801", "@ts+t3\n253402300800000", "@ts+t\n~",
                "@ts+t\n1\n^", "@ts+t\n1.5", "@ts+t\nabc", "@ts^x+t\n1", "@ts+t+\n1", "@ts+t^x\n1", "@ts+t4\n1", "@ts+tx\n1",
                "@ts+t\n9223372036854775807")) {
            assertThatThrownBy(() -> DocCodec.decode(doc)).as(doc).isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void streamAndByteReadersDecodeTimeColumns() throws Exception {
        List<Object> rows = List.of(row("k", 1, "ts", "2026-11-01T08:05:51Z"), row("k", 2, "ts", "2026-11-01T08:09:50Z"));
        String doc = enc(rows);
        assertThat(DocCodec.decode(doc.getBytes(StandardCharsets.UTF_8))).isEqualTo(rows);
        List<Object> streamed = new ArrayList<>();
        try (JDogoStreamReader r = new JDogoStreamReader(new StringReader(doc))) {
            while (r.hasNext()) streamed.add(r.next());
        }
        assertThat(streamed).isEqualTo(rows);
    }
}
