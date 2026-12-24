package com.jdogo.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class JDogoCliTest {

    @TempDir
    Path tempDir;

    @Test
    void testHelpCommand() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = JDogoCli.run(new String[]{"--help"}, new PrintStream(out), new PrintStream(err));

        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("JDogo CLI");
        assertThat(out.toString()).contains("compact");
    }

    @Test
    void testCompactAndDecode() throws Exception {
        Path jsonFile = tempDir.resolve("test.json");
        String json = """
                [
                  {"id": 1, "name": "Alice"},
                  {"id": 2, "name": "Bob"}
                ]
                """;
        Files.writeString(jsonFile, json);

        ByteArrayOutputStream compactOut = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int compactExit = JDogoCli.run(new String[]{"compact", jsonFile.toString()}, new PrintStream(compactOut), new PrintStream(err));

        assertThat(compactExit).isEqualTo(0);
        String compactText = compactOut.toString().trim();
        assertThat(compactText).contains("@id,name");
        assertThat(compactText).contains("1,Alice");

        // Now test decode
        Path jdogoFile = tempDir.resolve("test.jdogo");
        Files.writeString(jdogoFile, compactText);

        ByteArrayOutputStream decodeOut = new ByteArrayOutputStream();
        int decodeExit = JDogoCli.run(new String[]{"decode", jdogoFile.toString()}, new PrintStream(decodeOut), new PrintStream(err));

        assertThat(decodeExit).isEqualTo(0);
        assertThat(decodeOut.toString()).contains("Alice");
        assertThat(decodeOut.toString()).contains("Bob");
    }

    @Test
    void testTokensCommand() throws Exception {
        Path jsonFile = tempDir.resolve("users.json");
        String json = """
                [
                  {"id": 1, "name": "Alice", "role": "admin", "department": "engineering"},
                  {"id": 2, "name": "Bob", "role": "engineer", "department": "engineering"},
                  {"id": 3, "name": "Charlie", "role": "designer", "department": "product"}
                ]
                """;
        Files.writeString(jsonFile, json);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = JDogoCli.run(new String[]{"tokens", jsonFile.toString()}, new PrintStream(out), new PrintStream(err));

        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("JDogo Token & Compression Analysis");
        assertThat(out.toString()).contains("Token Reduction");
    }

    @Test
    void testDiffCommand() throws Exception {
        Path f1 = tempDir.resolve("state1.json");
        Path f2 = tempDir.resolve("state2.json");

        Files.writeString(f1, "{\"k1\":\"v1\", \"k2\":\"old\"}");
        Files.writeString(f2, "{\"k1\":\"v1\", \"k2\":\"new\", \"k3\":\"added\"}");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = JDogoCli.run(new String[]{"diff", f1.toString(), f2.toString()}, new PrintStream(out), new PrintStream(err));

        assertThat(exit).isEqualTo(0);
        String diffOutput = out.toString();
        assertThat(diffOutput).contains("!JDOGO/2 @mode DELTA");
        assertThat(diffOutput).contains("k2=new");
        assertThat(diffOutput).contains("+k3=added");
    }

    @Test
    void testSchemaCommand() throws Exception {
        Path jsonFile = tempDir.resolve("sample.json");
        String json = """
                [
                  {"id": 101, "name": "Alice", "score": 98.5, "active": true}
                ]
                """;
        Files.writeString(jsonFile, json);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = JDogoCli.run(new String[]{"schema", jsonFile.toString()}, new PrintStream(out), new PrintStream(err));

        assertThat(exit).isEqualTo(0);
        String output = out.toString();
        assertThat(output).contains("=== Inferred JDogo Schema ===");
        assertThat(output).contains("id: INT32");
        assertThat(output).contains("name: STRING");
        assertThat(output).contains("score: DOUBLE");
        assertThat(output).contains("active: BOOLEAN");
    }

    @Test
    void testValidateCommand() throws Exception {
        // 1. Valid compact format
        Path validCompact = tempDir.resolve("valid.jdogo");
        Files.writeString(validCompact, "@id,name,role\n1|Alice|admin\n2|Bob|editor\n");

        ByteArrayOutputStream out1 = new ByteArrayOutputStream();
        ByteArrayOutputStream err1 = new ByteArrayOutputStream();
        int exit1 = JDogoCli.run(new String[]{"validate", validCompact.toString()}, new PrintStream(out1), new PrintStream(err1));
        assertThat(exit1).isEqualTo(0);
        assertThat(out1.toString()).contains("✓ Valid JDogo Compact payload");

        // 2. Invalid compact format (mismatched columns)
        Path invalidCompact = tempDir.resolve("invalid.jdogo");
        Files.writeString(invalidCompact, "@id,name,role\n1|Alice\n");

        ByteArrayOutputStream out2 = new ByteArrayOutputStream();
        ByteArrayOutputStream err2 = new ByteArrayOutputStream();
        int exit2 = JDogoCli.run(new String[]{"validate", invalidCompact.toString()}, new PrintStream(out2), new PrintStream(err2));
        assertThat(exit2).isEqualTo(1);
        assertThat(err2.toString()).contains("✗ Validation failed");

        // 3. Valid typed format
        Path validTyped = tempDir.resolve("valid_typed.jdogo");
        Files.writeString(validTyped, "!JDOGO/2 @schema User\n(id=1, name=\"Alice\")\n");

        ByteArrayOutputStream out3 = new ByteArrayOutputStream();
        ByteArrayOutputStream err3 = new ByteArrayOutputStream();
        int exit3 = JDogoCli.run(new String[]{"validate", validTyped.toString()}, new PrintStream(out3), new PrintStream(err3));
        assertThat(exit3).isEqualTo(0);
        assertThat(out3.toString()).contains("✓ Valid JDogo Typed payload");
    }

    @Test
    void testBenchmarkCommand() throws Exception {
        Path jsonFile = tempDir.resolve("bench.json");
        String json = """
                [
                  {"id": 1, "device": "sensor-1", "value": 24.5},
                  {"id": 2, "device": "sensor-2", "value": 26.1}
                ]
                """;
        Files.writeString(jsonFile, json);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = JDogoCli.run(new String[]{"benchmark", jsonFile.toString()}, new PrintStream(out), new PrintStream(err));

        assertThat(exit).isEqualTo(0);
        String output = out.toString();
        assertThat(output).contains("=== JDogo Serialization & Deserialization Benchmark ===");
        assertThat(output).contains("Encode Throughput");
        assertThat(output).contains("Decode Throughput");
    }

    @Test
    void testMcpHelp() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = JDogoCli.run(new String[]{"mcp", "--help"}, new PrintStream(out), new PrintStream(err));
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("JDogo MCP Server");
    }

    @Test
    void testCostCommand() throws Exception {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < 60; i++) sb.append(i > 0 ? "," : "").append("{\"id\":").append(i).append(",\"name\":\"User ").append(i).append("\",\"role\":\"").append(i % 3 == 0 ? "Analyst" : "Engineer").append("\"}");
        java.nio.file.Path f = java.nio.file.Files.createTempFile("jdogo-cost", ".json");
        java.nio.file.Files.writeString(f, sb.append("]").toString());
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(), err = new java.io.ByteArrayOutputStream();
        int exit = JDogoCli.run(new String[]{"cost", f.toString(), "--price-in", "0.15", "--price-out", "0.60", "--calls", "1,000,000", "--output-tokens", "5"},
                new java.io.PrintStream(out), new java.io.PrintStream(err));
        String s = out.toString();
        org.junit.jupiter.api.Assertions.assertEquals(0, exit, err.toString());
        org.junit.jupiter.api.Assertions.assertTrue(s.contains("JSON") && s.contains("JDOGO_AUTO") && s.contains("Saving: $"), s);
        java.io.ByteArrayOutputStream e2 = new java.io.ByteArrayOutputStream();
        org.junit.jupiter.api.Assertions.assertEquals(1, JDogoCli.run(new String[]{"cost", f.toString()}, new java.io.PrintStream(new java.io.ByteArrayOutputStream()), new java.io.PrintStream(e2)));
        org.junit.jupiter.api.Assertions.assertTrue(e2.toString().contains("--price-in"));
    }

    @Test
    void compactTimeDeltasWritesTimeColumns() throws Exception {
        Path jsonFile = tempDir.resolve("times.json");
        Files.writeString(jsonFile, "[{\"k\":1,\"ts\":\"2026-11-01T08:05:51Z\"},{\"k\":2,\"ts\":\"2026-11-01T08:09:50Z\"}]");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertThat(JDogoCli.run(new String[]{"compact", jsonFile.toString(), "--time-deltas"}, new PrintStream(out), new PrintStream(err))).isEqualTo(0);
        // The same bytes as the spec example (time_vectors.json) and every other SDK.
        assertThat(out.toString().trim()).isEqualTo("@k,ts+t\n1,1793520351\n2,239");

        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        assertThat(JDogoCli.run(new String[]{"compact", jsonFile.toString()}, new PrintStream(plain), new PrintStream(err))).isEqualTo(0);
        assertThat(plain.toString()).doesNotContain("+t");

        ByteArrayOutputStream typedErr = new ByteArrayOutputStream();
        assertThat(JDogoCli.run(new String[]{"compact", "-t", "--time-deltas", jsonFile.toString()}, new PrintStream(new ByteArrayOutputStream()), new PrintStream(typedErr))).isEqualTo(1);
        assertThat(typedErr.toString()).contains("--time-deltas");
    }
}
