package com.jdogo.ai;

import static org.junit.jupiter.api.Assertions.*;

import com.jdogo.ai.tokenizer.MeasurementMethod;
import com.jdogo.api.FormatMode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class JDogoAITest {

    @Test
    public void testOptimizeTabularDataSavesTokens() {
        List<Map<String, Object>> users = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            Map<String, Object> u = new LinkedHashMap<>();
            u.put("id", i);
            u.put("name", "User_" + i);
            u.put("role", i % 2 == 0 ? "ENGINEER" : "ARCHITECT");
            u.put("active", true);
            u.put("score", 98.5);
            users.add(u);
        }

        OptimizationResult result = JDogoAI.analyze(users, OptimizationOptions.builder()
                .model("gpt-4o")
                .mode(OptimizationMode.AUTO)
                .build());

        assertEquals(FormatMode.COMPACT, result.selectedFormat());
        assertTrue(result.savesTokens(), "Should save tokens on 50 repetitive records");
        assertTrue(result.netTokenSavingsPercent() > 30.0, "Net savings should exceed 30% even including format instructions");
        assertEquals(MeasurementMethod.EXACT_BPE, result.measurementMethod());
        assertNotNull(result.encodedPayload());
    }

    @Test
    public void testTinyPayloadFallsBackToJsonInAutoMode() {
        // A single tiny scalar or record: format instructions overhead (approx 25 tokens) exceeds savings!
        Map<String, Object> single = Map.of("id", 1);

        OptimizationResult result = JDogoAI.analyze(single, OptimizationOptions.builder()
                .model("gpt-4o")
                .mode(OptimizationMode.AUTO)
                .build());

        // Because instruction overhead negates the savings on 1 tiny record, AUTO mode should pick JSON!
        assertEquals(FormatMode.JSON, result.selectedFormat());
        assertEquals(0, result.instructionOverheadTokens());
    }

    @Test
    public void testForceModes() {
        Map<String, Object> single = Map.of("id", 1, "status", "OK");

        OptimizationResult forcedJson = JDogoAI.analyze(single, OptimizationOptions.builder()
                .mode(OptimizationMode.FORCE_JSON)
                .build());
        assertEquals(FormatMode.JSON, forcedJson.selectedFormat());

        OptimizationResult forcedCompact = JDogoAI.analyze(single, OptimizationOptions.builder()
                .mode(OptimizationMode.FORCE_JDOGO)
                .build());
        assertEquals(FormatMode.COMPACT, forcedCompact.selectedFormat());
    }

    @Test
    public void testAccuracyFirstSelectionDiagnosis() {
        List<Map<String, Object>> list = new ArrayList<>();
        String[] depts = {"Engineering", "Sales", "Marketing", "Finance", "Legal"};
        String[] roles = {"Developer", "Manager", "Analyst", "Lead", "Director"};
        for (int i = 1; i <= 100; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", i);
            m.put("username", "user_" + i);
            m.put("email", "employee" + i + "@corp.com");
            m.put("department", depts[i % depts.length]);
            m.put("role", roles[i % roles.length]);
            m.put("active", i % 2 == 0);
            list.add(m);
        }

        for (String modelId : List.of("google/gemini-2.5-flash", "anthropic/claude-haiku-5.5", "openai/gpt-4o-mini")) {
            OptimizationResult res = JDogoAI.analyze(list, OptimizationOptions.builder()
                    .model(modelId)
                    .policy(OptimizationPolicy.ACCURACY_FIRST)
                    .build());
            System.out.printf("MODEL: %s -> %s (Raw: %d, Instr: %d)%n",
                    modelId, res.explanation(), res.optimizedTokens(), res.instructionOverheadTokens());
            System.out.println("Payload starts with:\n" + res.rawPayload().substring(0, Math.min(res.rawPayload().length(), 150)));
        }
    }

    @Test
    public void testAutoSelectsStandardAndProducesByteIdenticalPromptForEnterpriseData() {
        List<Map<String, Object>> list = new ArrayList<>();
        String[] depts = {"Engineering", "Sales", "Marketing", "Finance", "Legal"};
        String[] roles = {"Developer", "Manager", "Analyst", "Lead", "Director"};
        for (int i = 1; i <= 100; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", i);
            m.put("username", "user_" + i);
            m.put("email", "employee" + i + "@corp.com");
            m.put("department", depts[i % depts.length]);
            m.put("role", roles[i % roles.length]);
            m.put("active", i % 2 == 0);
            list.add(m);
        }

        String question = "Find the user where id is 77. What is their department? Respond with only the department name.";
        String canonicalStandardPayload = com.jdogo.core.doc.DocCodec.encodeStandard(list);
        // AUTO now ships the key-preserving payload with an instruction that explains only the header features used.
        String canonicalLegiblePayload = com.jdogo.core.doc.DocCodec.encodeLegibleKeys(list);
        String expectedLegiblePrompt = OptimizationResult.layoutCounted(JDogoAI.instructionFor(canonicalLegiblePayload), canonicalLegiblePayload, question);

        // Verify FORCE_JDOGO_STANDARD
        OptimizationResult forceStd = JDogoAI.analyze(list, OptimizationOptions.builder()
                .mode(OptimizationMode.FORCE_JDOGO_STANDARD)
                .build());
        assertEquals(canonicalStandardPayload, forceStd.rawPayload());

        // Test across both validated commercial models and unvalidated models
        for (String modelId : List.of("google/gemini-2.5-flash", "anthropic/claude-haiku-5.5", "openai/gpt-4o-mini", "unvalidated-unknown/model-x")) {
            OptimizationResult res = JDogoAI.analyze(list, OptimizationOptions.builder()
                    .model(modelId)
                    .policy(OptimizationPolicy.ACCURACY_FIRST)
                    .build());

            // 1. Must select legible strategy under ACCURACY_FIRST for >= 20 rows
            assertTrue(res.explanation().contains("JDOGO_LEGIBLE") || res.explanation().contains("JDOGO_STANDARD"),
                    "AUTO mode must select JDOGO_LEGIBLE or JDOGO_STANDARD for 100-row enterprise dataset on model: " + modelId);

            // 2. Raw payload must match canonical DocCodec.encodeLegible byte-for-byte
            assertEquals(canonicalLegiblePayload, res.rawPayload());

            // 3. Prompt formatted by formatPrompt(question) must be byte-for-byte identical to canonical JDogo Legible prompt
            assertEquals(expectedLegiblePrompt, res.formatPrompt(question),
                    "Formatted prompt must be byte-for-byte character-identical to canonical JDogo Legible prompt for model: " + modelId);

            // 4. Must not contain dictionary or delta headers
            String header = res.rawPayload().substring(0, res.rawPayload().indexOf('\n'));
            assertFalse(header.contains(";"), "Legible payload header must not contain dictionary definitions (';')");
            assertFalse(header.contains("+"), "Legible payload header must not contain delta declarations ('+')");
        }
    }

    @Test
    public void autoKeepsIdentifierValuesVerbatim() {
        List<Map<String, Object>> ledger = new ArrayList<>();
        String[] st = {"SETTLED", "FLAGGED", "FAILED", "AUDITED", "PENDING"};
        for (int i = 1; i <= 100; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("tx_id", "TX_" + (100000 + i));
            m.put("account_from", "ACC_" + i);
            m.put("account_to", "ACC_" + (i + 7));
            m.put("amount", i * 100 + 0.5);
            m.put("status", st[(i - 1) % 5]);
            ledger.add(m);
        }
        for (String modelId : List.of("openai/gpt-4o-mini", "google/gemini-2.5-flash", "mistralai/mistral-large-4-0")) {
            OptimizationResult res = JDogoAI.analyze(ledger, OptimizationOptions.builder()
                    .model(modelId)
                    .policy(OptimizationPolicy.ACCURACY_FIRST)
                    .build());
            assertTrue(res.explanation().contains("JDOGO_LEGIBLE_KEYS"), res.explanation());
            assertEquals(com.jdogo.core.doc.DocCodec.encodeLegibleKeys(ledger), res.rawPayload());
            assertTrue(res.rawPayload().contains("\nTX_100042,"), "key column must keep its TX_ prefix");
            assertTrue(res.rawPayload().startsWith("@tx_id,account_from,account_to,amount,status\nTX_100001,ACC_1,ACC_8,"), res.rawPayload().substring(0, 60));
            assertEquals(OptimizationResult.layoutCounted(JDogoAI.instructionFor(res.rawPayload()), res.rawPayload(), "Q"), res.formatPrompt("Q"));
            assertTrue(res.formatPrompt("Q").contains("\n\nData (100 rows):\n@tx_id,"), res.formatPrompt("Q").substring(0, 200));

            // Opt-in: the same table uses no JDogo feature, so it goes out as plain CSV with no instruction.
            OptimizationResult csv = JDogoAI.analyze(ledger, OptimizationOptions.builder()
                    .model(modelId).policy(OptimizationPolicy.ACCURACY_FIRST).plainCsv(true).build());
            assertTrue(csv.explanation().contains("PLAIN_CSV"), csv.explanation());
            assertEquals(res.rawPayload().substring(1), csv.rawPayload());
            assertEquals("", csv.instruction());
            assertEquals("Data:\n" + csv.rawPayload() + "\n\nQuestion: Q", csv.formatPrompt("Q")); // plain CSV: not an @ table, no count
            assertTrue(csv.netTokenSavings() > res.netTokenSavings());
            assertEquals(com.jdogo.core.doc.DocCodec.decode(res.rawPayload()), JDogoAI.decodePayload(csv.rawPayload()));
        }
    }

    @Test
    public void countedLayoutLabelsOnlyRowTables() {
        assertEquals("I\n\nData (2 rows):\n@a,b\n1,2\n3,4\n\nQuestion: Q", OptimizationResult.layoutCounted("I", "@a,b\n1,2\n3,4", "Q"));
        assertEquals("Data (1 row):\n@:id\nx k=1\n\nQuestion: Q", OptimizationResult.layoutCounted("", "@:id\nx k=1", "Q"));
        assertEquals(OptimizationResult.layout("I", "@=a,b\n1,2", "Q"), OptimizationResult.layoutCounted("I", "@=a,b\n1,2", "Q"));
        assertEquals(OptimizationResult.layout("I", "[1,2]", "Q"), OptimizationResult.layoutCounted("I", "[1,2]", "Q"));
        assertEquals(-1, OptimizationResult.tableRows("{\"a\":1}"));
    }

    @Test
    public void plainTableDetection() {
        assertTrue(JDogoAI.isPlainTable("@id,name\n1,a\n2,b"));
        assertFalse(JDogoAI.isPlainTable("@id,name\n1,\n2,b"), "empty cell = missing field");
        assertFalse(JDogoAI.isPlainTable("@id,name\n1,~\n2,b"), "null");
        assertFalse(JDogoAI.isPlainTable("@id,name\n1,\"007\""), "quoted string");
        assertFalse(JDogoAI.isPlainTable("@id,name^P_\n1,a"), "prefix column");
        assertFalse(JDogoAI.isPlainTable("@id,w=X\n1\n2"), "constant column");
        assertFalse(JDogoAI.isPlainTable("@:id,type\n1,a k=v"), "hybrid rows");
        assertFalse(JDogoAI.isPlainTable("@id,name\n1,a,b"), "extra cell");
        assertFalse(JDogoAI.isPlainTable("[1,2]"));
        // A table that uses JDogo features is not turned into CSV even when asked.
        List<Map<String, Object>> users = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            Map<String, Object> u = new LinkedHashMap<>();
            u.put("id", i);
            u.put("warehouse", "WH-EAST"); // constant column: 'warehouse=WH-EAST' needs the instruction
            u.put("qty", i * 3);
            users.add(u);
        }
        OptimizationResult r = JDogoAI.analyze(users, OptimizationOptions.builder().plainCsv(true).build());
        assertFalse(r.explanation().contains("PLAIN_CSV"), r.explanation());
        assertEquals(com.jdogo.core.doc.DocCodec.decode(r.rawPayload()), JDogoAI.decodePayload(r.rawPayload()));
    }

    @Test
    public void instructionDescribesOnlyTheFeaturesInTheHeader() {
        String plain = JDogoAI.instructionFor("@id,name\n1,a\n2,b");
        assertFalse(plain.contains("^") || plain.contains("$") || plain.contains("~") || plain.contains("col=V"), plain);
        String rich = JDogoAI.instructionFor("@sku,warehouse=WH-EAST,email$@acme.io,code^SKU-\nA,b,1\nB,~,2");
        // Concrete notes name each column: live traces showed models puzzling over the abstract 'col$S' line.
        assertEquals("Data is a CSV table of all 2 rows (the complete result; nothing was left out): the first line (after '@') names the columns, then one row per line."
                + " 'col=V' means every row has value V; that column is not repeated in the rows."
                + " In column email (header 'email$@acme.io'), every value ends with '@acme.io'; the rows leave that part out."
                + " In column code (header 'code^SKU-'), every value starts with 'SKU-'; the rows leave that part out. '~' is null.", rich);
        String nested = JDogoAI.instructionFor("@order_id,customer{id,city},items[]{sku,qty}\nO1,C1,Paris,[S1,1;S2,2]");
        assertEquals("Data is a table of 1 row, one per line after the '@' header line. Each row's cells, in order: order_id, customer.id, customer.city, items."
                + " items is a list in [ ] with one entry per ';'; each entry is sku,qty.", nested);
        assertEquals("Data is a table of 1 row, one per line after the '@' header line. Each row's cells, in order: id, meta, tags."
                + " meta is written as (a,b), left empty when missing."
                + " tags is a list in [ ] with one entry per ';'; each entry is (t,p) or ~."
                + " In column tags.p (header 'p^\"x,y\"'), every value starts with 'x,y'; the rows leave that part out.",
                JDogoAI.instructionFor("@id,meta?{a,b},tags[]?{t,p^\"x,y\"}\n1,(2,3),[(u,v)]"));
        // A header it cannot parse falls back to the generic line instead of failing.
        assertEquals(JDogoAI.JDOGO_INSTRUCTION_CONCISE, JDogoAI.instructionFor("@a{b\n1"));
        assertEquals(JDogoAI.JDOGO_INSTRUCTION_DICT, JDogoAI.instructionFor("@status@A;B\n0\n1"));
        assertEquals("JDogo: '@' header, rows newline-separated.", JDogoAI.conciseInstructionFor("@id,city\n1,İzmir\n2,Oslo"));
        assertEquals("JDogo: '@' header (^P prefix), rows newline-separated, '~' null.", JDogoAI.conciseInstructionFor("@id^TX_,v\n1,~\n2,3"));
        assertEquals(JDogoAI.JDOGO_INSTRUCTION_CONCISE, JDogoAI.conciseInstructionFor("@id^A,v$B\n1,~"));
        assertEquals(JDogoAI.JDOGO_INSTRUCTION_CONCISE, JDogoAI.conciseInstructionFor("@id,n+5\n1,2"));
        assertTrue(JDogoAI.instructionFor("@id,page,device\nE1,home,\nE2,,web").contains("empty cell"));
        assertFalse(plain.contains("empty cell"), plain);
    }

    @Test
    public void autoWritesWideSparseTablesAsHybridRows() {
        String[] extra = {"user", "session", "page", "referrer", "device", "country", "campaign", "variant", "latency"};
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("event_id", "EVT-" + (900000 + i));
            m.put("type", i % 3 == 0 ? "click" : "view");
            m.put(extra[i % extra.length], extra[i % extra.length] + "_" + i);
            m.put(extra[(i + 4) % extra.length], 100 + i);
            rows.add(m);
        }
        OptimizationResult res = JDogoAI.analyze(rows, OptimizationOptions.builder().model("openai/gpt-4o-mini").build());
        assertTrue(res.rawPayload().startsWith("@:event_id,type\nEVT-900000,click user=user_0 device=100\n"), res.rawPayload().substring(0, 60));
        String prompt = res.formatPrompt("How many?");
        assertTrue(prompt.startsWith("Data has all 50 rows (the complete result; nothing was left out), one per line after the '@:' header line. Each row starts with event_id, type (comma-separated)"), prompt.substring(0, 120));
        assertFalse(prompt.contains("'~' is null"), prompt.substring(0, 200));
        assertEquals(rows, com.jdogo.core.doc.DocCodec.decode(res.rawPayload()));
    }

    @Test
    public void questionQuotedColumnsStayVerbatimAndRowCountIsStated() {
        List<Map<String, Object>> people = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", i);
            m.put("email", "person" + (char) ('a' + i % 26) + i + "@acme.io");
            people.add(m);
        }
        String q = "Find the person where email is persone4@acme.io. What is their id?";
        String blind = com.jdogo.core.doc.DocCodec.encodeLegibleKeys(people);
        String aware = com.jdogo.core.doc.DocCodec.encodeLegibleKeys(people, q);
        assertTrue(blind.startsWith("@id,email$@acme.io"), blind.substring(0, 30));
        assertTrue(aware.startsWith("@id,email\n1,personb1@acme.io"), aware.substring(0, 40));
        OptimizationResult res = JDogoAI.analyze(people, OptimizationOptions.builder()
                .model("openai/gpt-4o-mini").question(q).build());
        assertEquals(aware, res.rawPayload());
        assertTrue(res.formatPrompt(q).startsWith("Data is a CSV table of all 30 rows (the complete result; nothing was left out):"), res.formatPrompt(q));
        assertTrue(res.formatPrompt(q).endsWith("\n\nQuestion: " + q));
    }

    @Test
    public void testGroundingCountDetection() {
        assertTrue(JDogoAI.isCountQuestion("How many users are in Legal?"));
        assertTrue(JDogoAI.isCountQuestion("How many orders were paid?"));
        assertTrue(JDogoAI.isCountQuestion("How many users are valid?"));
        assertTrue(JDogoAI.isCountQuestion("Count the FAILED transactions."));
        assertTrue(JDogoAI.isCountQuestion("Number of items in Hardware?"));

        assertFalse(JDogoAI.isCountQuestion("What is the phone number of user 1?"));
        assertFalse(JDogoAI.isCountQuestion("What is the order number of the last row?"));
        assertFalse(JDogoAI.isCountQuestion("Which users are in Legal?"));
        assertFalse(JDogoAI.isCountQuestion("List the ids of users in Legal."));
    }

    @Test
    public void testGroundingRewriteAndOptions() {
        List<Map<String, Object>> users = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            Map<String, Object> u = new LinkedHashMap<>();
            u.put("id", i);
            u.put("name", "User_" + i);
            u.put("dept", i % 2 == 0 ? "Legal" : "Engineering");
            users.add(u);
        }

        String qCount = "How many users are in Legal? Respond with only the count.";
        OptimizationResult optUngrounded = JDogoAI.analyze(users, OptimizationOptions.builder().groundCounts(false).build());
        OptimizationResult optGrounded = JDogoAI.analyze(users, OptimizationOptions.builder().groundCounts(true).build());

        String promptUngrounded = optUngrounded.formatPrompt(qCount);
        String promptGrounded = optGrounded.formatPrompt(qCount);

        assertTrue(promptGrounded.contains("First list the id of every matching row, separated by commas. Then write a final line exactly: Count: <number>"));
        assertFalse(promptGrounded.contains("Respond with only the count"));

        // Data block byte identity
        String dataUngrounded = promptUngrounded.substring(0, promptUngrounded.indexOf("\n\nQuestion:"));
        String dataGrounded = promptGrounded.substring(0, promptGrounded.indexOf("\n\nQuestion:"));
        assertEquals(dataUngrounded, dataGrounded);

        // Cap check: 201 rows
        List<Map<String, Object>> bigUsers = new ArrayList<>();
        for (int i = 1; i <= 201; i++) {
            Map<String, Object> u = new LinkedHashMap<>();
            u.put("id", i);
            u.put("val", i);
            bigUsers.add(u);
        }
        OptimizationResult optBig = JDogoAI.analyze(bigUsers, OptimizationOptions.builder().groundCounts(true).build());
        assertFalse(optBig.formatPrompt(qCount).contains("Count: <number>"));

        // Table without ID
        List<Map<String, Object>> noId = List.of(Map.of("name", "A", "val", 1), Map.of("name", "B", "val", 2));
        OptimizationResult optNoId = JDogoAI.analyze(noId, OptimizationOptions.builder().groundCounts(true).build());
        assertFalse(optNoId.formatPrompt(qCount).contains("Count: <number>"));

        // Custom idColumn (with enough rows to select JDogo over JSON fallback)
        List<Map<String, Object>> custom = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            custom.add(Map.of("sku", "SKU-" + i, "val", i));
        }
        OptimizationResult optCustom = JDogoAI.analyze(custom, OptimizationOptions.builder().groundCounts(true).idColumn("sku").build());
        assertTrue(optCustom.formatPrompt(qCount).contains("First list the sku of every matching row"));

        // Invalid idColumn throws IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () -> {
            JDogoAI.analyze(custom, OptimizationOptions.builder().groundCounts(true).idColumn("missing").build());
        });
    }

    @Test
    public void testParseGroundedAnswer() {
        JDogoAI.GroundedAnswer a1 = JDogoAI.parseGroundedAnswer("**Count: 7**");
        assertEquals(7, a1.count());
        assertTrue(a1.ids().isEmpty());
        assertFalse(a1.consistent());

        JDogoAI.GroundedAnswer a2 = JDogoAI.parseGroundedAnswer("TX_1, TX_2\nCount: 2");
        assertEquals(2, a2.count());
        assertEquals(List.of("TX_1", "TX_2"), a2.ids());
        assertTrue(a2.consistent());

        JDogoAI.GroundedAnswer a3 = JDogoAI.parseGroundedAnswer("TX_1, TX_2\nCount: 3");
        assertEquals(3, a3.count());
        assertFalse(a3.consistent());

        JDogoAI.GroundedAnswer a4 = JDogoAI.parseGroundedAnswer("I think 5");
        assertNull(a4.count());
        assertFalse(a4.consistent());

        JDogoAI.GroundedAnswer a5 = JDogoAI.parseGroundedAnswer("Matching IDs: TX_1, TX_2\n\nCount: 2");
        assertEquals(2, a5.count());
        assertEquals(List.of("TX_1", "TX_2"), a5.ids());
        assertTrue(a5.consistent());
    }
}
