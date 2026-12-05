package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocCodecTest {

    // ------------------------------------------------------------ helpers

    static boolean same(Object a, Object b) {
        if (a == null || b == null) return a == b;
        if (a instanceof Number x && b instanceof Number y) {
            return new BigDecimal(x.toString()).compareTo(new BigDecimal(y.toString())) == 0;
        }
        if (a instanceof Map<?, ?> m && b instanceof Map<?, ?> n) {
            if (m.size() != n.size()) return false;
            Iterator<? extends Map.Entry<?, ?>> i = m.entrySet().iterator(), j = n.entrySet().iterator();
            while (i.hasNext()) {
                Map.Entry<?, ?> e = i.next(), f = j.next();
                if (!Objects.equals(e.getKey(), f.getKey()) || !same(e.getValue(), f.getValue())) return false;
            }
            return true;
        }
        if (a instanceof List<?> l && b instanceof List<?> k) {
            if (l.size() != k.size()) return false;
            for (int i = 0; i < l.size(); i++) if (!same(l.get(i), k.get(i))) return false;
            return true;
        }
        return a.equals(b) && a.getClass() == b.getClass();
    }

    static void roundTrip(Object v) {
        String wire = DocCodec.encode(v);
        Object back = DocCodec.decode(wire, 1000, 1_000_000);
        assertThat(same(v, back)).as("wire:\n%s\nexpected: %s\nactual:   %s", wire, v, back).isTrue();
    }

    static Map<String, Object> obj(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    // ------------------------------------------------------------ curated edge cases

    @Test
    void recordLinesKeepTheLeadingZero() {
        // Spec 2.1 rule 5.6: readable output writes 0.5; ".5" in a record line would read back as text.
        List<Object> rows = List.of(obj("A", 0.5), obj("A", 0.5));
        String text = DocCodec.encodeLegibleKeys(rows);
        assertThat(text).isEqualTo("@:A\n0.5\n0.5");
        assertThat(DocCodec.decode(text).toString()).isEqualTo(DocCodec.decode("[{A:0.5},{A:0.5}]").toString());
    }

    @Test
    void windowsLineEndingsBetweenRows() {
        // Spec 2.0 section 1: a reader accepts "\n" or "\r\n" between lines; Python, TypeScript, Go, Dart and Swift do.
        for (String lf : List.of("@a,b\n1,2\n3,4", "@{}a\nk1,1\nk2,2", "@=a,b\n1,x", "@[]\n1,2\n3,4", "@a,o?{x}\n1,(2)\n2,~")) {
            String crlf = lf.replace("\n", "\r\n");
            assertThat(DocCodec.decode(crlf)).as(crlf).isEqualTo(DocCodec.decode(lf));
            assertThat(DocCodec.decode(crlf + "\r\n")).as(crlf).isEqualTo(DocCodec.decode(lf));
        }
        assertThatThrownBy(() -> DocCodec.decode("@a\r1\r2")).isInstanceOf(IllegalArgumentException.class); // a lone \r is not a line end
    }

    @Test
    void scalarsAndEmpties() {
        for (Object v : new Object[]{null, "", " ", "x", "42", 42, 3.5, true, false, "null", "true", "~", "@x", "a,b|c", "q\"uote", "line\nbreak",
                new ArrayList<>(), new LinkedHashMap<>(), List.of(List.of()), List.of(new LinkedHashMap<>(), new LinkedHashMap<>()),
                Arrays.asList(1, "a", null, true, obj("k", "v"), List.of(1, 2, 3), 2.5, "")}) {
            roundTrip(v);
        }
    }

    @Test
    void singleRowStaysAList() {
        Object back = DocCodec.decode(DocCodec.encode(List.of(obj("a", 1, "b", "two"))), 100, 1000);
        assertThat(back).isInstanceOf(List.class);
    }

    @Test
    void ambiguousStringsAndNumbers() {
        List<Object> rows = new ArrayList<>();
        String[] s = {"null", "true", "false", "123", "007", "1e5", "-0", "3.0", "", " padded ", "0x1F", "NaN", "Infinity", "~", "[]", "{}", ".5", "-.5", "1.", "+1", "\u200bz"};
        for (int i = 0; i < s.length; i++) rows.add(obj("id", i, "v", s[i]));
        roundTrip(rows);
        Object[] nums = {new BigInteger("9007199254740993"), Long.MAX_VALUE, Long.MIN_VALUE, new BigDecimal("1e308"), new BigDecimal("0.0000001"),
                new BigDecimal("123456789.123456789"), -5, 0, new BigDecimal("3.0"), 3, 0.1, 0.5, -0.5, 1.0E10, 12345.678, new BigDecimal("-0.25")};
        List<Object> nr = new ArrayList<>();
        for (int i = 0; i < nums.length; i++) nr.add(obj("id", i, "n", nums[i]));
        roundTrip(nr);
        roundTrip(Arrays.asList(nums));
    }

    @Test
    void oddKeysAndSparse() {
        List<Object> rows = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            rows.add(obj("a.b", i, "with space", "s" + i, "ключ", "u", "colon:key", i, "", "e" + i, "123", i, "@id", "x", "~t", "t", "k=v", 1, "k;v", 2, "(p)", 3, "a?", 4, "a+", 5, "a^", 6));
        }
        roundTrip(rows);
        List<Object> sparse = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            Map<String, Object> m = obj("id", i);
            if (i % 2 == 0) m.put("a", i % 4 == 0 ? null : i);
            if (i % 3 == 0) m.put("b", "text " + i);
            sparse.add(m);
        }
        roundTrip(sparse);
    }

    @Test
    void nestedShapes() {
        List<Object> rows = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            List<Object> conds = new ArrayList<>();
            for (int k = 0; k < i % 3; k++) conds.add(obj("code", "C" + k, "display", "Cond " + k, "onset", 2000 + i));
            rows.add(obj("id", "pt-" + (100 + i), "name", obj("given", "G" + i, "family", "F"), "conditions", conds,
                    "maybe", i % 4 == 0 ? null : obj("x", i), "opt", i % 5 == 0 ? obj("y", 1) : null,
                    "calls", i % 2 == 0 ? Arrays.asList(obj("id", "c" + i, "fn", obj("name", "f", "args", obj("a", i))), null) : List.of(),
                    "vitals", obj("bp", obj("sys", 100 + i, "dia", 70), "hr", 60)));
        }
        roundTrip(rows);
    }

    @Test
    void keyOrderConflictFallsBackLosslessly() {
        roundTrip(List.of(obj("a", 1, "b", 2), obj("b", 3, "a", 4)));
        roundTrip(List.of(obj("a", 1, "b", 2), obj("a", 3, "c", 9, "b", 4), obj("c", 1)));
    }

    @Test
    void keyedAndMatrix() {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < 10; i++) m.put("user-" + i, obj("plan", i % 2 == 0 ? "free" : "pro", "n", i));
        m.put("we|ird,key", obj("plan", "x", "n", 1));
        m.put("", obj("plan", "y", "n", 2));
        roundTrip(m);
        List<Object> mat = new ArrayList<>();
        for (int i = 0; i < 5; i++) mat.add(Arrays.asList(0.5 + i, -0.25, "s,t", null, true));
        roundTrip(mat);
    }

    @Test
    void deltaDictPrefixConst() {
        List<Object> rows = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            rows.add(obj("ts", 1_760_000_000L + i * 3, "sensor", "temp-01", "status", i % 7 == 0 ? "WARN-LONG-STATUS" : "OK-LONG-STATUS", "ord", "ord-" + (9100 + i), "msg", "msg_0" + i, "v", i * 0.1));
        }
        roundTrip(rows);
        String wire = DocCodec.encode(rows);
        assertThat(wire).contains("sensor=temp-01").contains("ts+");
    }

    // ------------------------------------------------------------ fuzz

    private static final String[] POOL = {"a", "b", "c", "id", "name", "x y", "", "k:v", "@", "~", "a.b", "é", "日本", "ok", "WARN", "OK", "pt-", "ord-1", "ord-2"};
    private static final String[] STR = {"hello", "", " ", "null", "true", "1", "1.5", "-3", "007", "a,b", "a|b", "q\"q", "back\\slash", "nl\nnl", "tab\t", "[x]", "{y}", "(z)", "x;y",
            "~", "@h", "ok", "OK", "WARN", "pt-100", "pt-101", "pt-102", "ord-9", "ord-10", "ord-11", "日本語", "😀", "e\u0301", "\u0001", "+", "^p", "=v", " lead", "trail "};

    private static Object scalar(Random r) {
        return switch (r.nextInt(9)) {
            case 0 -> null;
            case 1 -> r.nextBoolean();
            case 2 -> r.nextInt(2000) - 1000;
            case 3 -> r.nextLong();
            case 4 -> Math.round(r.nextDouble() * 1000) / 10.0;
            case 5 -> new BigDecimal(r.nextInt(100000)).movePointLeft(r.nextInt(8));
            default -> STR[r.nextInt(STR.length)];
        };
    }

    private static Object tree(Random r, int depth) {
        int c = r.nextInt(depth <= 0 ? 1 : 6);
        if (c <= 1) return scalar(r);
        if (c <= 3) {
            List<Object> l = new ArrayList<>();
            int n = r.nextInt(5);
            for (int i = 0; i < n; i++) l.add(tree(r, depth - 1));
            return l;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        int n = r.nextInt(5);
        for (int i = 0; i < n; i++) m.put(POOL[r.nextInt(POOL.length)], tree(r, depth - 1));
        return m;
    }

    /** Table-like data with shared shapes, which exercises the header machinery harder. */
    private static Object table(Random r) {
        String[] cols = new String[1 + r.nextInt(6)];
        for (int i = 0; i < cols.length; i++) cols[i] = POOL[r.nextInt(POOL.length)] + (r.nextBoolean() ? "" : i);
        int rows = 1 + r.nextInt(30);
        List<Object> out = new ArrayList<>();
        long ts = r.nextInt(100000);
        for (int i = 0; i < rows; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (int c = 0; c < cols.length; c++) {
                if (r.nextInt(10) == 0) continue;
                Object v = switch (c % 5) {
                    case 0 -> ts += r.nextInt(5);
                    case 1 -> STR[20 + r.nextInt(8)];
                    case 2 -> r.nextInt(4) == 0 ? null : (Object) r.nextInt(100);
                    case 3 -> r.nextInt(3) == 0 ? tree(r, 2) : "same-const-value";
                    default -> r.nextInt(3) == 0 ? obj("p", r.nextInt(3), "q", STR[r.nextInt(STR.length)]) : Arrays.asList(obj("z", r.nextInt(9), "w", "ww"), obj("z", 1, "w", "ww"));
                };
                m.put(cols[c], v);
            }
            out.add(m);
        }
        return out;
    }

    @Test
    void fuzzRandomTrees() {
        Random r = new Random(20260717);
        for (int i = 0; i < 20000; i++) roundTrip(tree(r, 4));
    }

    @Test
    void fuzzTables() {
        Random r = new Random(7);
        for (int i = 0; i < 6000; i++) roundTrip(table(r));
    }

    @Test
    void fuzzNestedTables() {
        Random r = new Random(99);
        for (int i = 0; i < 4000; i++) {
            List<Object> rows = new ArrayList<>();
            int n = 1 + r.nextInt(12);
            for (int k = 0; k < n; k++) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", k);
                m.put("o", r.nextInt(4) == 0 ? null : r.nextInt(5) == 0 ? new LinkedHashMap<>() : obj("p", STR[r.nextInt(STR.length)], "q", obj("r", r.nextInt(3), "s", tree(r, 1))));
                if (r.nextBoolean()) m.put("l", r.nextInt(3) == 0 ? new ArrayList<>() : Arrays.asList(obj("a", STR[r.nextInt(STR.length)], "b", r.nextInt(3)), r.nextBoolean() ? null : obj("a", "x", "b", 2), obj("a", "y")));
                rows.add(m);
            }
            roundTrip(rows);
            roundTrip(obj("rows", rows, "meta", obj("n", n)));
        }
    }

    @Test
    void testCompiledSchema() {
        List<Map<String, Object>> rows = List.of(
                obj("id", 1, "name", "Alice", "score", 95.5, "active", true),
                obj("id", 2, "name", "Bob", "score", 88.0, "active", false)
        );
        DocCodec.CompiledSchema schema = DocCodec.compile(rows);
        assertThat(schema).isNotNull();
        String wire = schema.encode(rows);
        assertThat(wire).startsWith("@");
        Object back = DocCodec.decode(wire);
        assertThat(same(rows, back)).isTrue();
    }

    @Test
    void testDocCodecBuilder() {
        DocCodec.Engine engine = DocCodec.builder()
                .maxDepth(500)
                .maxCollection(50_000)
                .rleRepeat(true)
                .deltaCompression(true)
                .build();

        assertThat(engine.config().maxDepth()).isEqualTo(500);
        assertThat(engine.config().maxCollection()).isEqualTo(50_000);
        assertThat(engine.config().rleRepeat()).isTrue();
        assertThat(engine.config().deltaCompression()).isTrue();

        List<Map<String, Object>> data = List.of(obj("x", 10, "y", 20));
        String wire = engine.encode(data);
        Object decoded = engine.decode(wire);
        assertThat(same(data, decoded)).isTrue();
    }

    @Test
    void testAffixMiddlesThatLookLikeMarkersRoundTrip() {
        // A middle starting with '~' was read back as null, and a lone '^' as "same as the row above"
        String[][] sets = {
                {"PAY-X-~", "PAY-X-~2", "PAY-X-^", "PAY-X-^", "PAY-X-alpha"},
                {"~@company.internal", "^@company.internal", "~1@company.internal", "x@company.internal"},
                {"$US-PAY-alpha", "$US-PAY-beta", "$US-PAY-gamma", "$US-PAY-delta"},
        };
        for (String[] vals : sets) {
            List<Object> rows = new ArrayList<>();
            for (String v : vals) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("a", v);
                rows.add(m);
            }
            String text = DocCodec.encode(rows);
            assertThat(DocCodec.decode(text)).as(text).isEqualTo(rows);
        }
    }

    @Test
    void testEncoderDepthLimitDefault64() {
        // Depth 64: 64 levels of nested single-element maps
        Map<String, Object> root64 = new HashMap<>();
        Map<String, Object> cur = root64;
        for (int i = 1; i < 64; i++) {
            Map<String, Object> next = new HashMap<>();
            cur.put("k", next);
            cur = next;
        }
        cur.put("k", "leaf");

        // Exactly depth 64 should succeed
        String encoded64 = DocCodec.encode(root64);
        assertThat(encoded64).isNotNull();

        // Depth 65: 65 levels of nested maps
        Map<String, Object> root65 = new HashMap<>();
        cur = root65;
        for (int i = 1; i < 65; i++) {
            Map<String, Object> next = new HashMap<>();
            cur.put("k", next);
            cur = next;
        }
        cur.put("k", "leaf");

        // Depth 65 must fail fast on encode
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> {
            DocCodec.encode(root65);
        });

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> {
            DocCodec.encodeStandard(root65);
        });

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> {
            DocCodec.encodeLegibleKeys(root65);
        });

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> {
            DocCodec.encodeInline(root65);
        });
    }

    @Test
    void testEncoderDepthLimitCustom() {
        Map<String, Object> root = new HashMap<>();
        Map<String, Object> cur = root;
        for (int i = 1; i < 10; i++) {
            Map<String, Object> next = new HashMap<>();
            cur.put("k", next);
            cur = next;
        }
        cur.put("k", "leaf");

        DocCodec.Engine engineStrict = DocCodec.builder().maxDepth(5).build();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> {
            engineStrict.encode(root);
        });

        DocCodec.Engine enginePermissive = DocCodec.builder().maxDepth(20).build();
        String wire = enginePermissive.encode(root);
        assertThat(wire).isNotNull();
    }

    @Test
    void testDocTypeAdapterRegistration() {
        DocTypeAdapter<java.util.UUID> uuidAdapter = new DocTypeAdapter<>() {
            @Override
            public Class<java.util.UUID> targetType() {
                return java.util.UUID.class;
            }

            @Override
            public String serialize(java.util.UUID value) {
                return value.toString();
            }

            @Override
            public java.util.UUID deserialize(String text) {
                return java.util.UUID.fromString(text);
            }
        };

        DocCodec.Engine engine = DocCodec.builder()
                .registerAdapter(uuidAdapter)
                .build();

        assertThat(engine.config().adapters()).containsKey(java.util.UUID.class);
    }

    @Test
    void testRichSyntaxErrorDiagnostics() {
        String invalid = "@id,name\n1,Alice\n2,Bob,extra";
        try {
            DocCodec.decode(invalid);
            org.junit.jupiter.api.Assertions.fail("Expected decode exception");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage())
                    .contains("line")
                    .contains("col")
                    .contains("offset")
                    .contains("^");
        }
    }

    @Test
    void testEncodeStandardNeverEmitsDittoMarks() {
        List<Map<String, Object>> rows = List.of(
                obj("id", 1, "department", "Engineering", "role", "Developer", "active", true),
                obj("id", 2, "department", "Engineering", "role", "Developer", "active", true),
                obj("id", 3, "department", "Engineering", "role", "Developer", "active", true)
        );

        String std = DocCodec.encodeStandard(rows);
        assertThat(std).startsWith("@id,department,role,active\n");
        assertThat(std).doesNotContain("^");
        assertThat(std).contains("Engineering");
        assertThat(std.split("\n")).hasSize(4);

        Object decoded = DocCodec.decode(std);
        assertThat(decoded).isInstanceOf(List.class);
        List<?> decodedList = (List<?>) decoded;
        assertThat(decodedList).hasSize(3);
    }

    @Test
    void testEngineRleRepeatDisabled() {
        List<Map<String, Object>> rows = List.of(
                obj("id", 1, "status", "ACTIVE"),
                obj("id", 2, "status", "ACTIVE"),
                obj("id", 3, "status", "INACTIVE")
        );

        DocCodec.Engine engineNoRepeat = DocCodec.builder().rleRepeat(false).build();
        String encodedNoRepeat = engineNoRepeat.encode(rows);
        assertThat(encodedNoRepeat).doesNotContain("^");
        assertThat(encodedNoRepeat).contains("1,ACTIVE\n2,ACTIVE\n3,INACTIVE");

        DocCodec.Engine engineWithRepeat = DocCodec.builder().rleRepeat(true).build();
        String encodedWithRepeat = engineWithRepeat.encode(rows);
        assertThat(encodedWithRepeat).contains("^");
    }

    @Test
    void testEncodeInlineMapsAndLists() {
        Map<String, Object> map = obj("key", "val", "num", 42);
        String inlineMap = DocCodec.encodeInline(map);
        assertThat(inlineMap).doesNotContain("\n");
        assertThat(inlineMap).doesNotContain("@");
        assertThat(inlineMap).isEqualTo("{key:val,num:42}");

        List<Object> list = List.of(1, 2, "hello");
        String inlineList = DocCodec.encodeInline(list);
        assertThat(inlineList).doesNotContain("\n");
        assertThat(inlineList).isEqualTo("[1,2,hello]");
    }

    @Test
    void testSeparatorSnappedPrefixAndSuffixHoisting() {
        // email numbers differ from usernames so the collapse guard leaves both hoists in place
        List<Map<String, Object>> rows = List.of(
                obj("tx_id", "TX_100001", "username", "user_1", "email", "employee501@corp.com", "status", "ACTIVE"),
                obj("tx_id", "TX_100002", "username", "user_2", "email", "employee502@corp.com", "status", "ACTIVE"),
                obj("tx_id", "TX_100003", "username", "user_3", "email", "employee503@corp.com", "status", "PENDING")
        );

        String legible = DocCodec.encodeLegible(rows);
        assertThat(legible).contains("^TX_");
        assertThat(legible).contains("^user_");
        assertThat(legible).contains("^employee$@corp.com");
        assertThat(legible).contains("100001,1,501,ACTIVE");
        assertThat(legible).contains("100002,2,502,ACTIVE");
        assertThat(legible).contains("100003,3,503,PENDING");

        // Verify lossless round-trip decoding
        Object decoded = DocCodec.decode(legible);
        assertThat(decoded).isInstanceOf(List.class);
        List<?> list = (List<?>) decoded;
        assertThat(list).hasSize(3);
        Map<?, ?> first = (Map<?, ?>) list.get(0);
        assertThat(first.get("tx_id")).isEqualTo("TX_100001");
        assertThat(first.get("username")).isEqualTo("user_1");
        assertThat(first.get("email")).isEqualTo("employee501@corp.com");
        assertThat(first.get("status")).isEqualTo("ACTIVE");
    }

    @Test
    void testEncodeLegibleDisablesDictionaryAndDittos() {
        List<Map<String, Object>> rows = List.of(
                obj("id", 1, "department", "Engineering", "role", "Developer"),
                obj("id", 2, "department", "Engineering", "role", "Developer"),
                obj("id", 3, "department", "Engineering", "role", "Developer"),
                obj("id", 4, "department", "Engineering", "role", "Developer")
        );

        String legible = DocCodec.encodeLegible(rows);
        // department and role are constant across all 4 rows, so they become constants
        assertThat(legible).contains("=Engineering");
        assertThat(legible).contains("=Developer");
        // Must NOT contain dictionary syntax (@v1;v2) or ditto marks
        assertThat(legible).doesNotContain("@Engineering;");
        assertThat(legible).doesNotContain("\n^");

        Object decoded = DocCodec.decode(legible);
        assertThat(same(rows, decoded)).isTrue();
    }

    // ------------------------------------------------------------ collapse guard

    private static List<Map<String, Object>> collapsingUsers(int n) {
        String[] depts = {"Engineering", "Sales", "Marketing", "Finance", "Legal"};
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            rows.add(obj("id", i, "username", "user_" + i, "email", "employee" + i + "@corp.com",
                    "department", depts[i % depts.length]));
        }
        return rows;
    }

    private static List<String> dataLines(String doc) {
        List<String> lines = new ArrayList<>(Arrays.asList(doc.split("\n")));
        lines.remove(0);
        return lines;
    }

    @Test
    void collapseGuardStopsHoistingThatDuplicatesAnotherColumn() {
        List<Map<String, Object>> rows = collapsingUsers(100);
        String legible = DocCodec.encodeLegible(rows);

        // username would collapse to the id value under any hoist, so it stays verbatim;
        // email keeps only its suffix so its cells read employee77, not 77
        assertThat(legible.split("\n")[0]).isEqualTo("@id,username,email$@corp.com,department");
        assertThat(dataLines(legible)).contains("77,user_77,employee77,Marketing");
        for (String line : dataLines(legible)) {
            String[] cells = line.split(",");
            assertThat(cells[1]).isNotEqualTo(cells[0]);
            assertThat(cells[2]).isNotEqualTo(cells[0]);
        }
        assertThat(same(rows, DocCodec.decode(legible))).isTrue();
    }

    @Test
    void collapseGuardKeepsHoistsThatStayDistinct() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            rows.add(obj("tx_id", "TX_" + (100000 + i), "account_from", "ACC_" + (i % 25),
                    "account_to", "ACC_" + ((i + 7) % 25), "amount", 100.0 * i + 0.5));
        }
        String legible = DocCodec.encodeLegible(rows);
        assertThat(legible.split("\n")[0]).isEqualTo("@tx_id^TX_,account_from^ACC_,account_to^ACC_,amount");
        assertThat(same(rows, DocCodec.decode(legible))).isTrue();
    }

    @Test
    void collapseGuardComparesTwoHoistedColumnsWithEachOther() {
        // order_ref and invoice_ref share the same number; hoisting both would print 1,1 / 2,2 ...
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            rows.add(obj("order_ref", "ORD-" + (5000 + i), "invoice_ref", "INV-" + (5000 + i), "qty", i % 7));
        }
        String legible = DocCodec.encodeLegible(rows);
        String header = legible.split("\n")[0];
        // exactly one of the two keeps its prefix
        assertThat(header.contains("order_ref^ORD-") ^ header.contains("invoice_ref^INV-")).isTrue();
        for (String line : dataLines(legible)) {
            String[] cells = line.split(",");
            assertThat(cells[0]).isNotEqualTo(cells[1]);
        }
        assertThat(same(rows, DocCodec.decode(legible))).isTrue();
    }

    @Test
    void collapseGuardIgnoresOccasionalCoincidences() {
        // code suffix equals qty in only a few rows: below the threshold, hoisting stays
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 40; i++) {
            rows.add(obj("code", "SKU-" + (i * 37), "qty", i <= 3 ? i * 37 : i));
        }
        String legible = DocCodec.encodeLegible(rows);
        assertThat(legible.split("\n")[0]).isEqualTo("@code^SKU-,qty");
        assertThat(same(rows, DocCodec.decode(legible))).isTrue();
    }

    @Test
    void collapseGuardAlsoAppliesToOptimizedEncoding() {
        List<Map<String, Object>> rows = collapsingUsers(100);
        String optimized = DocCodec.encodeOptimized(rows);
        for (String line : dataLines(optimized)) {
            String[] cells = line.split(",");
            assertThat(cells[2]).isNotEqualTo(cells[0]);
        }
        assertThat(same(rows, DocCodec.decode(optimized))).isTrue();
    }

    @Test
    void testEncodeLegibleKeysPreservesIdentifiers() {
        String[] statuses = {"PENDING", "SETTLED", "FLAGGED", "FAILED", "AUDITED"};
        List<Map<String, Object>> ledger = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            ledger.add(obj("tx_id", "TX_" + (100000 + i),
                    "account_from", "ACC_" + (i % 25),
                    "account_to", "ACC_" + ((i + 7) % 25),
                    "amount", 100.0 * i + 0.5,
                    "status", statuses[i % statuses.length]));
        }

        String ledgerEncoded = DocCodec.encodeLegibleKeys(ledger);
        String ledgerHeader = ledgerEncoded.split("\n")[0];
        // account_from/account_to are code-like references (ACC_17): hoisting ACC_ would leave bare
        // numbers, which made Gemini count "from ACC_1" rows in both account columns (8 instead of 4).
        assertThat(ledgerHeader).isEqualTo("@tx_id,account_from,account_to,amount,status");

        String[] ledgerLines = ledgerEncoded.split("\n");
        assertThat(ledgerLines[42]).startsWith("TX_100042,ACC_17,ACC_24,");
        Object decodedLedger = DocCodec.decode(ledgerEncoded);
        assertThat(same(ledger, decodedLedger)).isTrue();

        List<Map<String, Object>> users = collapsingUsers(100);
        String usersEncoded = DocCodec.encodeLegibleKeys(users);
        String usersHeader = usersEncoded.split("\n")[0];
        assertThat(usersHeader).isEqualTo("@id,username,email$@corp.com,department");

        Object decodedUsers = DocCodec.decode(usersEncoded);
        assertThat(same(users, decodedUsers)).isTrue();

        // Also verify on 6-field users
        String[] depts = {"Engineering", "Sales", "Marketing", "Finance", "Legal"};
        String[] roles = {"Developer", "Manager", "Analyst", "Lead", "Director"};
        List<Map<String, Object>> fullUsers = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            fullUsers.add(obj("id", i, "username", "user_" + i, "email", "employee" + i + "@corp.com",
                    "department", depts[i % depts.length], "role", roles[i % roles.length], "active", (i % 2 == 0)));
        }
        String fullUsersEncoded = DocCodec.encodeLegibleKeys(fullUsers);
        assertThat(fullUsersEncoded.split("\n")[0]).isEqualTo("@id,username,email$@corp.com,department,role,active");
        assertThat(DocCodec.encodeLegibleKeys(fullUsers)).isEqualTo(DocCodec.encodeLegible(fullUsers));
        assertThat(same(fullUsers, DocCodec.decode(fullUsersEncoded))).isTrue();
    }

    @Test
    void legibleKeysKeepsCodeLikeValuesButStillHoistsReadableSuffixes() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 40; i++) {
            String[] names = {"alice", "bob", "chen", "dana", "eli"};
            rows.add(obj("customer", "CUST_" + (i % 9), "email", names[i % 5] + "." + i + "@acme.io", "n", i));
        }
        String enc = DocCodec.encodeLegibleKeys(rows);
        assertThat(enc.split("\n")[0]).isEqualTo("@customer,email$@acme.io,n");
        assertThat(enc.split("\n")[1]).isEqualTo("CUST_1,bob.1,1");
        assertThat(same(rows, DocCodec.decode(enc))).isTrue();
        // plain Legible keeps its old behaviour for comparison runs
        assertThat(DocCodec.encodeLegible(rows).split("\n")[0]).startsWith("@customer^CUST_");
    }

    @Test
    void legibleKeysWritesWholeNumberDecimalsAsIntegers() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 10; i++) rows.add(obj("sku", "SKU-" + i, "price", i % 2 == 0 ? i * 5.0 : i * 5.0 + 0.5));
        String enc = DocCodec.encodeLegibleKeys(rows);
        assertThat(enc.split("\n")[1]).isEqualTo("SKU-1,5.5");
        assertThat(enc.split("\n")[2]).isEqualTo("SKU-2,10");
        assertThat(DocCodec.encodeLegible(rows).split("\n")[2]).endsWith(",10.0");
        List<?> back = (List<?>) DocCodec.decode(enc);
        for (int i = 0; i < rows.size(); i++) {
            double expected = ((Number) rows.get(i).get("price")).doubleValue();
            double actual = ((Number) ((Map<?, ?>) back.get(i)).get("price")).doubleValue();
            assertThat(actual).isEqualTo(expected);
        }
    }

    @Test
    void sparseRowsWithOptionalFieldsInDifferentSubsetsStayATable() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(obj("id", "E1", "page", "home", "device", "web"));
        rows.add(obj("id", "E2", "user", "U7", "referrer", "ads", "country", "JP"));
        rows.add(obj("id", "E3", "page", "cart", "referrer", "mail"));
        rows.add(obj("id", "E4", "country", "DE"));
        for (String enc : List.of(DocCodec.encodeStandard(rows), DocCodec.encodeLegibleKeys(rows))) {
            assertThat(enc).startsWith("@id,");
            assertThat(enc.split("\n")).hasSize(5);
            assertThat(same(rows, DocCodec.decode(enc))).isTrue();
        }
    }

    @Test
    void wideSparseRowsUseHybridRowsAndRoundTrip() throws Exception {
        String[] extra = {"user", "session", "page", "referrer", "device", "country", "campaign", "variant", "latency"};
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", "EVT-" + (900000 + i));
            m.put("type", i % 3 == 0 ? "click" : "view");
            m.put(extra[i % extra.length], i % 5 == 0 ? "a, \"b\" {c}" : (Object) (1000 + i));
            if (i % 4 == 0) m.put(extra[(i + 3) % extra.length], null);
            rows.add(m);
        }
        String enc = DocCodec.encodeLegibleKeys(rows);
        assertThat(enc).startsWith("@:id,type\nEVT-900000,click user=\"a, \\\"b\\\" {c}\" referrer=~\nEVT-900001,view session=1001\n");
        assertThat(enc.split("\n")).hasSize(41);
        assertThat(DocCodec.decode(enc)).isEqualTo(rows);
        assertThat(DocCodec.decode(enc.getBytes(java.nio.charset.StandardCharsets.UTF_8))).isEqualTo(rows);
        assertThat(DocCodec.decode(new java.io.ByteArrayInputStream(enc.getBytes(java.nio.charset.StandardCharsets.UTF_8)))).isEqualTo(rows);
        // These rows have conflicting key orders (no table form), so the dense variant keeps the hybrid.
        assertThat(DocCodec.encodeLegibleKeysDense(rows, null)).isEqualTo(enc);
        // With a consistent key order the dense variant keeps one CSV table (empty cell = absent).
        List<Map<String, Object>> ordered = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", "EVT-" + (900000 + i));
            m.put("type", i % 3 == 0 ? "click" : "view");
            for (int k = 0; k < extra.length; k++) if ((i + k) % 4 == 0) m.put(extra[k], k == 2 ? "page_" + i : (Object) (1000 + i));
            ordered.add(m);
        }
        assertThat(DocCodec.encodeLegibleKeys(ordered)).startsWith("@:id,type\n");
        String dense0 = DocCodec.encodeLegibleKeysDense(ordered, null);
        assertThat(dense0).startsWith("@id,type,").doesNotStartWith("@:");
        assertThat(DocCodec.decode(dense0)).isEqualTo(ordered);
        // Same rows with every field filled stay a CSV table.
        List<Map<String, Object>> dense = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.get("id"));
            m.put("type", r.get("type"));
            for (String k : extra) m.put(k, r.containsKey(k) ? r.get(k) : 1);
            dense.add(m);
        }
        assertThat(DocCodec.encodeLegibleKeys(dense)).startsWith("@id,type,");
        // Plain Standard and Legible encodings are unchanged.
        assertThat(DocCodec.encodeStandard(rows)).doesNotStartWith("@:");
    }

    @Test
    void hybridRowsKeepTypesQuotingAndNestedValues() {
        List<Map<String, Object>> rows = new ArrayList<>();
        String[] keys = {"k1", "k2", "k3", "k4", "k5", "k6", "k7", "k8", "k9"};
        Object[] vals = {"007", "true", "~", "", "New York", "a=b", 12.5, 3.0, false, null, obj("x", 1, "y", List.of(1, 2)), List.of("p", "q"), "x\ny", -4, "1e5"};
        for (int i = 0; i < vals.length; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", "R" + i);
            m.put(keys[i % keys.length], vals[i]);
            rows.add(m);
        }
        String enc = DocCodec.encodeLegibleKeys(rows);
        assertThat(enc).startsWith("@:id\nR0 k1=007\nR1 k2=\"true\"\nR2 k3=\"~\"\nR3 k4=\"\"\nR4 k5=\"New York\"");
        assertThat(same(rows, DocCodec.decode(enc))).isTrue();
        // No common leading column: every field is labelled.
        List<Map<String, Object>> loose = new ArrayList<>();
        for (int i = 0; i < 20; i++) loose.add(obj(keys[i % keys.length], i, keys[(i + 1) % keys.length], "v" + i));
        String looseEnc = DocCodec.encodeLegibleKeys(loose);
        assertThat(looseEnc).startsWith("@:\nk1=0 k2=v0\n");
        assertThat(same(loose, DocCodec.decode(looseEnc))).isTrue();
    }

    @Test
    void conflictingKeyOrderStillFallsBackAndRoundTrips() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(obj("a", 1, "b", 2));
        rows.add(obj("b", 3, "a", 4));
        String enc = DocCodec.encodeStandard(rows);
        Object back = DocCodec.decode(enc);
        assertThat(back).isEqualTo(rows);
    }

    @Test
    void legibleKeysUsesNestedHeadersForObjectsAndListsInRows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            List<Object> items = new ArrayList<>();
            for (int j = 0; j <= i % 3; j++) items.add(obj("sku", "SKU-" + (1000 + j + i), "qty", j + 1));
            rows.add(obj("order_id", "ORD-" + (5000 + i), "customer", obj("customer_id", "CUST_" + (i % 7), "city", "Paris"),
                    "items", items));
        }
        String enc = DocCodec.encodeLegibleKeys(rows);
        String header = enc.split("\n")[0];
        assertThat(header).contains("customer{").contains("items[]{sku,qty}");
        assertThat(enc.split("\n")[1]).startsWith("ORD-5001,CUST_1,");
        assertThat(enc).contains("SKU-1001");
        assertThat(same(rows, DocCodec.decode(enc))).isTrue();
        assertThat(enc.length()).isLessThan(DocCodec.encodeStandard(rows).length());
    }

    /**
     * Column kinds are inferred from the first 64 rows. Later rows must not lose data: a dictionary value
     * first seen after row 64 used to be written as "null", and a later decimal in a delta column was truncated.
     */
    @Test
    void rowsAfterTheInferenceSampleKeepTheirValues() {
        String[] names = {"Smith", "Johnson", "Williams"};
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", i);
            r.put("last", i < 70 ? names[i % 3] : "Davis");          // new dictionary value after row 64
            r.put("n", i < 80 ? (Object) i : (Object) (i + 0.5));     // decimal in a delta column after row 64
            r.put("code", i < 90 ? "ORD-" + (1000 + i) : "ORD-00" + i); // leading zeros after the sample
            rows.add(r);
        }
        String enc = DocCodec.encode(rows);
        assertThat(same(rows, DocCodec.decode(enc))).as(enc.substring(0, Math.min(200, enc.length()))).isTrue();
        assertThat(enc).doesNotContain(",null,");
    }

    /**
     * The compiled-schema cache is keyed by the first row's key shape. A later table with the same keys but
     * values that do not fit the cached columns must not reuse it: "X00000" was written as "" under "ORD-".
     */
    @Test
    void cachedSchemaIsNotReusedForValuesThatDoNotFit() {
        List<Map<String, Object>> first = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("created_at", String.format("ORD-%05d", i));
            first.add(r);
        }
        assertThat(same(first, DocCodec.decode(DocCodec.encode(first)))).isTrue();
        List<Map<String, Object>> second = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("created_at", i % 3 == 0 ? String.format("X%03d", i) : String.format("X%05d", i));
            second.add(r);
        }
        String enc = DocCodec.encode(second);
        assertThat(same(second, DocCodec.decode(enc))).as(enc).isTrue();
        List<Map<String, Object>> renamed = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("updated_at", String.format("ORD-%05d", i)); // same size and types, different key
            renamed.add(r);
        }
        assertThat(same(renamed, DocCodec.decode(DocCodec.encode(renamed)))).isTrue();
    }

    /** Minified JSON is valid JDogo: every JSON document decodes to the same value. */
    @Test
    void jsonDecodesUnchanged() {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("d", "x, y");
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("a", 1);
        obj.put("b", Arrays.asList(true, false, null));
        obj.put("c", inner);
        assertThat(same(obj, DocCodec.decode("{\"a\":1,\"b\":[true,false,null],\"c\":{\"d\":\"x, y\"}}"))).isTrue();

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object[] r : new Object[][] {{1, "Ana"}, {2, "Bo"}}) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r[0]); m.put("name", r[1]);
            rows.add(m);
        }
        assertThat(same(rows, DocCodec.decode("[{\"id\":1,\"name\":\"Ana\"},{\"id\":2,\"name\":\"Bo\"}]"))).isTrue();
        assertThat(same(List.of(), DocCodec.decode("[]"))).isTrue();
        assertThat(same(Map.of(), DocCodec.decode("{}"))).isTrue();
        assertThat(DocCodec.decode("\"plain string\"")).isEqualTo("plain string");
    }

    /** Repeat rule, same in all SDKs: booleans never use '^' (",true" is one token, ",^," two or three). */
    @Test
    void repeatedBooleansAreWrittenOutButLongerValuesUseTheDittoMark() {
        List<Map<String, Object>> ordered = new ArrayList<>();
        for (Object[] row : new Object[][] {{1, true, false}, {2, true, false}, {3, false, true}}) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", row[0]); r.put("a", row[1]); r.put("b", row[2]);
            ordered.add(r);
        }
        String enc = DocCodec.encode(ordered);
        assertThat(enc).doesNotContain("^");
        assertThat(same(ordered, DocCodec.decode(enc))).isTrue();

        List<Map<String, Object>> mixed = new ArrayList<>();
        for (Object[] row : new Object[][] {{"Paris", 3.5, 42}, {"Paris", 3.5, 42}, {"Oslo", 2.25, 9}}) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("city", row[0]); r.put("p", row[1]); r.put("m", row[2]);
            mixed.add(r);
        }
        String mixedEnc = DocCodec.encode(mixed);
        assertThat(mixedEnc.split("\n")[2]).isEqualTo("^,^,^");
        assertThat(same(mixed, DocCodec.decode(mixedEnc))).isTrue();
    }

    @Test
    void rejectsTheInputsThePythonAndTypeScriptDecodersReject() {
        // Found by scripts/fuzz_malformed.py: empty header names, and a trailing comma in an inline object.
        for (String text : List.of("@", "@{}", "@a{}", "@,b\n1,2", "{a:1,}", "{k:x{,}y:z}", "@=val",
                "\"\\u+001f\"", "\"\\u-001\"", "@a+\n1\n+5", "@a[]?{b}\n[(1);]",
                "@a+\n99999999999999999999", "@a+\n9223372036854775807\n1", "@a@x\n111111111111")) {
            assertThatThrownBy(() -> DocCodec.decode(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void streamReaderHoldsListsInRowsToTheCollectionLimit() {
        String big = "@a\n[" + String.join(",", java.util.Collections.nCopies(100_001, "1")) + "]";
        assertThatThrownBy(() -> DocCodec.decode(big)).hasMessageContaining("Maximum collection size");
        assertThatThrownBy(() -> new JDogoStreamReader(new java.io.StringReader(big)).forEachRemaining(r -> {}))
                .hasMessageContaining("Maximum collection size");
    }

    @Test
    void testSecurityHardeningDecoderCases() {
        // 1. Lone surrogates
        Object surrogate = DocCodec.decode("\"\\ud800\"");
        assertThat(surrogate).isEqualTo("\ud800");

        // 2. Invalid UTF-8 is rejected, never replaced with U+FFFD: overlong "/", a stray byte, a lone surrogate
        //    encoded in UTF-8, and a sequence cut short
        for (byte[] bad : new byte[][] {
                {'"', (byte) 0xC0, (byte) 0xAF, '"'}, {'"', (byte) 0xFF, '"'},
                {'"', (byte) 0xED, (byte) 0xA0, (byte) 0x80, '"'}, {'"', 'a', (byte) 0xE2, (byte) 0x82, '"'}}) {
            assertThatThrownBy(() -> ByteDocCodec.decode(bad))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("UTF-8");
            assertThatThrownBy(() -> DocCodec.decode(new java.io.ByteArrayInputStream(bad)))
                    .hasMessageContaining("UTF-8");
            byte[] table = concat("@a\n".getBytes(java.nio.charset.StandardCharsets.UTF_8), bad);
            assertThatThrownBy(() -> new JDogoStreamReader(new java.io.ByteArrayInputStream(table)).stream().toList())
                    .hasRootCauseInstanceOf(java.nio.charset.MalformedInputException.class);
        }
        // Valid multi-byte text still decodes
        assertThat(ByteDocCodec.decode("\"é😀東京\"".getBytes(java.nio.charset.StandardCharsets.UTF_8))).isEqualTo("é😀東京");

        // 3. \u0000 in strings and keys
        Object nullStr = DocCodec.decode("\"\\u0000\"");
        assertThat(nullStr).isEqualTo("\u0000");

        @SuppressWarnings("unchecked")
        Map<String, Object> nullKey = (Map<String, Object>) DocCodec.decode("{\"\\u0000\":1}");
        assertThat(nullKey.get("\u0000")).isEqualTo(1);

        // 4. 10 MB string
        String bigStr = "\"" + "a".repeat(10_000_000) + "\"";
        Object decodedBig = DocCodec.decode(bigStr);
        assertThat(((String) decodedBig).length()).isEqualTo(10_000_000);

        // 5. 64 and 65 levels of nesting
        String depth64 = "[".repeat(64) + "1" + "]".repeat(64);
        String depth65 = "[".repeat(65) + "1" + "]".repeat(65);
        assertThat(DocCodec.decode(depth64)).isNotNull();
        assertThatThrownBy(() -> DocCodec.decode(depth65))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("depth");
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
