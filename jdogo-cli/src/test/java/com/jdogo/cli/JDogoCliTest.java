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
        assertThat(compactText).contains("1|Alice");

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
}
