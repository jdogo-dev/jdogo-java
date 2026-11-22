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

        OptimizationResult result = JDogoAI.optimize(users, OptimizationOptions.builder()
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

        OptimizationResult result = JDogoAI.optimize(single, OptimizationOptions.builder()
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

        OptimizationResult forcedJson = JDogoAI.optimize(single, OptimizationOptions.builder()
                .mode(OptimizationMode.FORCE_JSON)
                .build());
        assertEquals(FormatMode.JSON, forcedJson.selectedFormat());

        OptimizationResult forcedCompact = JDogoAI.optimize(single, OptimizationOptions.builder()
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
            OptimizationResult res = JDogoAI.optimize(list, OptimizationOptions.builder()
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
        String expectedLegiblePrompt = OptimizationResult.layout(JDogoAI.instructionFor(canonicalLegiblePayload), canonicalLegiblePayload, question);

        // Verify FORCE_JDOGO_STANDARD
        OptimizationResult forceStd = JDogoAI.optimize(list, OptimizationOptions.builder()
                .mode(OptimizationMode.FORCE_JDOGO_STANDARD)
                .build());
        assertEquals(canonicalStandardPayload, forceStd.rawPayload());

        // Test across both validated commercial models and unvalidated models
        for (String modelId : List.of("google/gemini-2.5-flash", "anthropic/claude-haiku-5.5", "openai/gpt-4o-mini", "unvalidated-unknown/model-x")) {
            OptimizationResult res = JDogoAI.optimize(list, OptimizationOptions.builder()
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
            OptimizationResult res = JDogoAI.optimize(ledger, OptimizationOptions.builder()
                    .model(modelId)
                    .policy(OptimizationPolicy.ACCURACY_FIRST)
                    .build());
            assertTrue(res.explanation().contains("JDOGO_LEGIBLE_KEYS"), res.explanation());
            assertEquals(com.jdogo.core.doc.DocCodec.encodeLegibleKeys(ledger), res.rawPayload());
            assertTrue(res.rawPayload().contains("\nTX_100042,"), "key column must keep its TX_ prefix");
            assertTrue(res.rawPayload().startsWith("@tx_id,account_from,account_to,amount,status\nTX_100001,ACC_1,ACC_8,"), res.rawPayload().substring(0, 60));
            assertEquals(OptimizationResult.layout(JDogoAI.instructionFor(res.rawPayload()), res.rawPayload(), "Q"), res.formatPrompt("Q"));
        }
    }

    @Test
    public void instructionDescribesOnlyTheFeaturesInTheHeader() {
        String plain = JDogoAI.instructionFor("@id,name\n1,a\n2,b");
        assertFalse(plain.contains("^") || plain.contains("$") || plain.contains("~") || plain.contains("col=V"), plain);
        String rich = JDogoAI.instructionFor("@sku,warehouse=WH-EAST,email$@acme.io,code^SKU-\nA,b,1\nB,~,2");
        assertTrue(rich.contains("'col=V'"), rich);
        assertTrue(rich.contains("'col^P' / 'col$S'"), rich);
        assertTrue(rich.contains("'~' is null"), rich);
        String nested = JDogoAI.instructionFor("@order_id,customer{id,city},items[]{sku,qty}\nO1,C1,Paris,[S1,1;S2,2]");
        assertTrue(nested.contains("'col{a,b}'") && nested.contains("'col[]{a,b}'"), nested);
        assertEquals(JDogoAI.JDOGO_INSTRUCTION_DICT, JDogoAI.instructionFor("@status@A;B\n0\n1"));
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
        OptimizationResult res = JDogoAI.optimize(rows, OptimizationOptions.builder().model("openai/gpt-4o-mini").build());
        assertTrue(res.rawPayload().startsWith("@:event_id,type\nEVT-900000,click user=user_0 device=100\n"), res.rawPayload().substring(0, 60));
        String prompt = res.formatPrompt("How many?");
        assertTrue(prompt.startsWith("Data has 50 rows, one per line after the '@:' header line. Each row starts with event_id, type (comma-separated)"), prompt.substring(0, 120));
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
        OptimizationResult res = JDogoAI.optimize(people, OptimizationOptions.builder()
                .model("openai/gpt-4o-mini").question(q).build());
        assertEquals(aware, res.rawPayload());
        assertTrue(res.formatPrompt(q).startsWith("Data is a CSV table of 30 rows:"), res.formatPrompt(q));
        assertTrue(res.formatPrompt(q).endsWith("\n\nQuestion: " + q));
    }
}
