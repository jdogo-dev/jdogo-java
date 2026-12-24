package com.jdogo.bench;

import com.jdogo.core.doc.DocCodec;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Encode and decode speed for spec 2.2 time columns ({@code +t} / {@code +t3}), against the same rows written
 * without them. Fixed data (no randomness), warm-up, then several timed runs; prints the median per run.
 * Not a test (surefire runs *Test classes only). From the repository root:
 * <pre>
 * mvn -q -pl jdogo-core test-compile
 * java -cp jdogo-core/target/classes:jdogo-core/target/test-classes com.jdogo.bench.TimeColumnsBench [rows] [runs]
 * </pre>
 */
public final class TimeColumnsBench {
    private static final int WARMUP = 200;

    public static void main(String[] args) {
        int rows = args.length > 0 ? Integer.parseInt(args[0]) : 10_000;
        int runs = args.length > 1 ? Integer.parseInt(args[1]) : 50;
        System.out.printf("%d rows, median of %d runs after %d warm-up, Java %s%n", rows, runs, WARMUP, Runtime.version());
        DocCodec.EncodeOptions td = new DocCodec.EncodeOptions(true);
        for (boolean millis : new boolean[]{false, true}) {
            List<Map<String, Object>> data = rows(rows, millis);
            String tag = millis ? "+t3" : "+t";
            String plain = DocCodec.encode(data);
            String time = DocCodec.encode(data, td);
            if (!time.substring(0, time.indexOf('\n')).contains("at" + tag + ",")) throw new AssertionError("no time column in " + time.substring(0, 40));
            if (!DocCodec.decode(plain).equals(data) || !DocCodec.decode(time).equals(data)) throw new AssertionError("decoded values differ");
            report("encode, plain (" + tag + " data)", runs, () -> DocCodec.encode(data));
            report("encode, time column " + tag, runs, () -> DocCodec.encode(data, td));
            report("decode, plain (" + tag + " data)", runs, () -> DocCodec.decode(plain));
            report("decode, time column " + tag, runs, () -> DocCodec.decode(time));
        }
    }

    static List<Map<String, Object>> rows(int n, boolean millis) {
        List<Map<String, Object>> out = new ArrayList<>(n);
        long t = Instant.parse("2026-11-01T08:05:51Z").toEpochMilli();
        for (int i = 0; i < n; i++) {
            t += millis ? 250 + (i * 7919L) % 1500 : 1000L * (1 + (i * 31L) % 90);
            String iso = Instant.ofEpochMilli(t).toString(); // no fraction when the millis are 0
            if (millis && iso.length() == 20) iso = iso.substring(0, 19) + ".000Z";
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", i + 1);
            m.put("at", iso);
            m.put("sensor", "s" + (i % 12));
            m.put("value", (i * 37) % 1000);
            out.add(m);
        }
        return out;
    }

    static volatile Object sink;

    static void report(String label, int runs, java.util.function.Supplier<Object> task) {
        for (int i = 0; i < WARMUP; i++) sink = task.get();
        double[] ms = new double[runs];
        for (int i = 0; i < runs; i++) {
            long t0 = System.nanoTime();
            sink = task.get();
            ms[i] = (System.nanoTime() - t0) / 1e6;
        }
        Arrays.sort(ms);
        System.out.printf("%-32s %7.2f ms%n", label, ms[runs / 2]);
    }
}
