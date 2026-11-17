package com.jdogo.cli;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.jdogo.ai.optimizer.JDogoOptimizer;
import com.jdogo.ai.optimizer.OptimizedPayload;
import com.jdogo.ai.tokenizer.EncodingType;
import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.api.OptimizationStrategy;
import com.jdogo.context.core.ContextDelta;
import com.jdogo.context.core.ContextDiffEngine;
import com.jdogo.context.core.ContextSnapshot;
import com.jdogo.core.mapper.JDogoCoreMapper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;

/**
 * Command-line interface for JDogo.
 */
public class JDogoCli {

    private static final ObjectMapper jsonMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public static void main(String[] args) {
        int exitCode = run(args, System.out, System.err);
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    public static int run(String[] args, PrintStream out, PrintStream err) {
        if (args == null || args.length == 0 || args[0].equals("-h") || args[0].equals("--help") || args[0].equals("help")) {
            printHelp(out);
            return 0;
        }

        String command = args[0].toLowerCase();
        try {
            switch (command) {
                case "compact":
                    return executeCompact(args, out, err);
                case "decode":
                    return executeDecode(args, out, err);
                case "tokens":
                    return executeTokens(args, out, err);
                case "diff":
                    return executeDiff(args, out, err);
                case "schema":
                    return executeSchema(args, out, err);
                case "validate":
                    return executeValidate(args, out, err);
                case "benchmark":
                    return executeBenchmark(args, out, err);
                case "mcp":
                    return executeMcp(args, out, err);
                default:
                    err.println("Unknown command: " + command);
                    printHelp(err);
                    return 1;
            }
        } catch (Exception e) {
            err.println("Error executing '" + command + "': " + e.getMessage());
            return 2;
        }
    }

    private static int executeCompact(String[] args, PrintStream out, PrintStream err) throws Exception {
        boolean typed = false;
        String filePath = null;

        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("-t") || args[i].equals("--typed")) {
                typed = true;
            } else if (filePath == null) {
                filePath = args[i];
            }
        }

        String input = readInput(filePath);
        Object data = jsonMapper.readValue(input, Object.class);

        FormatMode mode = typed ? FormatMode.TYPED : FormatMode.COMPACT;
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(mode).build());
        String encoded = mapper.encode(data);
        out.println(encoded);
        return 0;
    }

    private static int executeDecode(String[] args, PrintStream out, PrintStream err) throws Exception {
        String filePath = args.length > 1 ? args[1] : null;
        String input = readInput(filePath);

        FormatMode mode = input.startsWith("!JDOGO/2") ? FormatMode.TYPED : FormatMode.COMPACT;
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(mode).build());
        Object decoded = mapper.decode(input, Object.class);

        out.println(jsonMapper.writeValueAsString(decoded));
        return 0;
    }

    private static int executeTokens(String[] args, PrintStream out, PrintStream err) throws Exception {
        String filePath = args.length > 1 ? args[1] : null;
        String input = readInput(filePath);

        Object data = jsonMapper.readValue(input, Object.class);
        JDogoOptimizer optimizer = JDogoOptimizer.builder()
                .formats(FormatMode.COMPACT, FormatMode.TYPED)
                .strategy(OptimizationStrategy.BALANCED)
                .encoding(EncodingType.CL100K_BASE)
                .build();

        OptimizedPayload result = optimizer.optimize(data);

        out.println("=== JDogo Token & Compression Analysis ===");
        out.println(String.format("Baseline JSON Tokens : %d (%d bytes)", result.baselineTokenCount(), result.baselineByteSize()));
        out.println(String.format("Optimal Format       : %s", result.format()));
        out.println(String.format("Optimized Tokens     : %d (%d bytes)", result.tokenCount(), result.byteSize()));
        out.println(String.format("Token Reduction      : %.2f%%", result.tokenReductionPercent()));
        out.println(String.format("Byte Reduction       : %.2f%%", result.byteReductionPercent()));
        out.println(String.format("Strategy Note        : %s", result.explanation()));
        out.println("===========================================");
        return 0;
    }

    private static int executeDiff(String[] args, PrintStream out, PrintStream err) throws Exception {
        if (args.length < 3) {
            err.println("Usage: jdogo diff <base_file.json> <new_file.json>");
            return 1;
        }

        String baseJson = readInput(args[1]);
        String newJson = readInput(args[2]);

        Map<String, Object> baseMap = jsonMapper.readValue(baseJson, new TypeReference<Map<String, Object>>() {});
        Map<String, Object> newMap = jsonMapper.readValue(newJson, new TypeReference<Map<String, Object>>() {});

        ContextSnapshot baseSnapshot = new ContextSnapshot("cli-context", "default", 1, System.currentTimeMillis(), baseMap);
        ContextDelta delta = ContextDiffEngine.diff(baseSnapshot, newMap);

        out.println(delta.toWireFormat());
        return 0;
    }

    private static int executeSchema(String[] args, PrintStream out, PrintStream err) throws Exception {
        String filePath = args.length > 1 ? args[1] : null;
        String input = readInput(filePath);
        Object data = jsonMapper.readValue(input, Object.class);

        Map<String, Object> sample = null;
        if (data instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> map) {
            sample = (Map<String, Object>) map;
        } else if (data instanceof Map<?, ?> map) {
            sample = (Map<String, Object>) map;
        }

        if (sample == null) {
            err.println("Cannot infer schema: Input must be a JSON object or array of objects.");
            return 1;
        }

        out.println("=== Inferred JDogo Schema ===");
        for (Map.Entry<String, Object> entry : sample.entrySet()) {
            String key = entry.getKey();
            Object val = entry.getValue();
            String typeName = "STRING";
            if (val instanceof Integer || val instanceof Short || val instanceof Byte) {
                typeName = "INT32";
            } else if (val instanceof Long) {
                typeName = "INT64";
            } else if (val instanceof Double || val instanceof Float) {
                typeName = "DOUBLE";
            } else if (val instanceof Boolean) {
                typeName = "BOOLEAN";
            } else if (val instanceof List) {
                typeName = "LIST";
            } else if (val instanceof Map) {
                typeName = "OBJECT";
            }
            out.printf("  - %s: %s%n", key, typeName);
        }
        out.println("=============================");
        return 0;
    }

    private static int executeValidate(String[] args, PrintStream out, PrintStream err) throws Exception {
        String filePath = args.length > 1 ? args[1] : null;
        String input = readInput(filePath).trim();

        if (input.isEmpty()) {
            err.println("Validation failed: Input is empty");
            return 1;
        }

        if (input.startsWith("!JDOGO/2")) {
            // Typed format validation
            try {
                JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TYPED).build());
                mapper.decode(input, Object.class);
                out.println("✓ Valid JDogo Typed payload (version 2)");
                return 0;
            } catch (Exception e) {
                err.println("✗ Validation failed: Invalid Typed payload: " + e.getMessage());
                return 1;
            }
        } else if (input.startsWith("@")) {
            // Compact tabular format validation
            String[] lines = input.split("\r?\n");
            String headerLine = lines[0].substring(1);
            String[] headers = headerLine.split(",");
            int colCount = headers.length;

            int rowCount = 0;
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.isEmpty()) continue;
                rowCount++;
                String[] tokens = line.split("\\|", -1);
                if (tokens.length != colCount) {
                    err.printf("✗ Validation failed on line %d: Expected %d columns but found %d%n", i + 1, colCount, tokens.length);
                    return 1;
                }
            }
            out.println("✓ Valid JDogo Compact payload");
            out.printf("  Columns (%d): [%s]%n", colCount, String.join(", ", headers));
            out.printf("  Rows        : %d%n", rowCount);
            return 0;
        } else {
            err.println("✗ Validation failed: Unrecognized JDogo header (must start with '@' or '!JDOGO/2')");
            return 1;
        }
    }

    private static int executeBenchmark(String[] args, PrintStream out, PrintStream err) throws Exception {
        String filePath = args.length > 1 ? args[1] : null;
        String input = readInput(filePath);
        Object data = jsonMapper.readValue(input, Object.class);

        int rows = (data instanceof Collection<?> c) ? c.size() : 1;
        int iterations = 1000;

        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.COMPACT).build());

        // Warmup
        for (int i = 0; i < 50; i++) {
            String s = mapper.encode(data);
            mapper.decode(s, Object.class);
        }

        // Measure Encode
        long startEncode = System.nanoTime();
        String encoded = "";
        for (int i = 0; i < iterations; i++) {
            encoded = mapper.encode(data);
        }
        long encodeNanos = System.nanoTime() - startEncode;
        double encodeMs = encodeNanos / 1_000_000.0;
        double encodeRps = ((double) rows * iterations) / (encodeNanos / 1_000_000_000.0);

        // Measure Decode
        long startDecode = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            mapper.decode(encoded, Object.class);
        }
        long decodeNanos = System.nanoTime() - startDecode;
        double decodeMs = decodeNanos / 1_000_000.0;
        double decodeRps = ((double) rows * iterations) / (decodeNanos / 1_000_000_000.0);

        int jsonBytes = input.getBytes(StandardCharsets.UTF_8).length;
        int jdogoBytes = encoded.getBytes(StandardCharsets.UTF_8).length;
        double reductionPct = ((double)(jsonBytes - jdogoBytes) / Math.max(1, jsonBytes)) * 100.0;

        out.println("=== JDogo Serialization & Deserialization Benchmark ===");
        out.printf("Iterations          : %,d%n", iterations);
        out.printf("Records / Batch     : %,d%n", rows);
        out.printf("Encode Throughput   : %,.0f records/sec (%.2f ms total)%n", encodeRps, encodeMs);
        out.printf("Decode Throughput   : %,.0f records/sec (%.2f ms total)%n", decodeRps, decodeMs);
        out.printf("JSON Size           : %,d bytes%n", jsonBytes);
        out.printf("JDogo Size          : %,d bytes (%.2f%% reduction)%n", jdogoBytes, reductionPct);
        out.println("=======================================================");
        return 0;
    }

    public static final long MAX_CLI_INPUT_BYTES = 50L * 1024 * 1024; // 50 MB limit

    private static String readInput(String source) throws IOException {
        if (source == null || source.equals("-")) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = System.in.read(buf)) != -1) {
                total += n;
                if (total > MAX_CLI_INPUT_BYTES) {
                    throw new IOException("Input stream exceeds maximum allowed payload limit (50 MB)");
                }
                baos.write(buf, 0, n);
            }
            return baos.toString(StandardCharsets.UTF_8);
        } else {
            java.nio.file.Path p = Paths.get(source);
            if (Files.size(p) > MAX_CLI_INPUT_BYTES) {
                throw new IOException("File size (" + Files.size(p) + " bytes) exceeds maximum allowed payload limit (50 MB)");
            }
            return Files.readString(p, StandardCharsets.UTF_8);
        }
    }

    private static int executeMcp(String[] args, PrintStream out, PrintStream err) throws Exception {
        if (args.length > 1 && (args[1].equals("-h") || args[1].equals("--help") || args[1].equals("help"))) {
            out.println("JDogo MCP Server - Model Context Protocol stdio server for AI agents");
            out.println("Usage: jdogo mcp [start]");
            out.println("Exposes JDogo state serialization, diffing, atomic patching, and compression to Claude Desktop & Cursor.");
            return 0;
        }
        com.jdogo.mcp.server.JDogoMcpServer server = new com.jdogo.mcp.server.JDogoMcpServer();
        server.startStdioServer(System.in, System.out);
        return 0;
    }

    private static void printHelp(PrintStream out) {
        out.println("JDogo CLI - LLM-Optimized Serialization & Context Exchange Tool");
        out.println("Usage: jdogo <command> [options] [arguments]");
        out.println();
        out.println("Commands:");
        out.println("  compact [-t|--typed] <file|->   Convert JSON input into JDogo compact/typed format");
        out.println("  decode <file|->                 Decode JDogo format back into standard JSON");
        out.println("  tokens <file|->                 Analyze token savings and compression ratio");
        out.println("  diff <file1.json> <file2.json>  Compute atomic context delta mutations between two states");
        out.println("  schema <file|->                 Infer JDogo schema types from JSON document or array");
        out.println("  validate <file|->               Validate structure and column alignment of JDogo document");
        out.println("  benchmark <file|->              Benchmark encode/decode throughput and footprint");
        out.println("  mcp [start]                     Start Model Context Protocol (MCP) stdio server for Claude/Cursor");
        out.println("  help, -h, --help                Show this help message");
    }
}
