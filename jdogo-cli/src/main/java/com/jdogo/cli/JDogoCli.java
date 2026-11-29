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
import com.jdogo.core.doc.DocCodec;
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
                case "cost":
                    return executeCost(args, out, err);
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
        boolean readable = false;
        String filePath = null;

        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("-t") || args[i].equals("--typed")) {
                typed = true;
            } else if (args[i].equals("-r") || args[i].equals("--readable")) {
                readable = true;
            } else if (filePath == null) {
                filePath = args[i];
            }
        }

        String input = readInput(filePath);
        Object data = jsonMapper.readValue(input, Object.class);

        if (readable) {
            // Full key names and values, no deltas, prefixes or ditto marks; `jdogo decode` reads it back.
            out.println(com.jdogo.core.doc.DocCodec.encodeLegibleKeys(data));
            return 0;
        }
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
        String filePath = null;
        String compareArg = "json,jdogo";
        String tokenizerArg = "o200k_base";
        String reportArg = null;

        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("--compare") && i + 1 < args.length) {
                compareArg = args[++i];
            } else if (args[i].startsWith("--compare=")) {
                compareArg = args[i].substring("--compare=".length());
            } else if (args[i].equals("--tokenizer") && i + 1 < args.length) {
                tokenizerArg = args[++i];
            } else if (args[i].startsWith("--tokenizer=")) {
                tokenizerArg = args[i].substring("--tokenizer=".length());
            } else if (args[i].equals("--report") && i + 1 < args.length) {
                reportArg = args[++i];
            } else if (args[i].startsWith("--report=")) {
                reportArg = args[i].substring("--report=".length());
            } else if (filePath == null && !args[i].startsWith("-")) {
                filePath = args[i];
            }
        }

        String input = readInput(filePath);
        Object data = jsonMapper.readValue(input, Object.class);

        int rows = (data instanceof Collection<?> c) ? c.size() : 1;
        int iterations = Math.min(1000, Math.max(50, 100_000 / Math.max(1, rows)));

        boolean doJson = compareArg.contains("json");
        boolean doToon = compareArg.contains("toon");
        boolean doJdogo = compareArg.contains("jdogo");

        JDogoMapper jsonCompactMapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.JSON).build());
        JDogoMapper jdogoMapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.COMPACT).build());
        JDogoMapper toonMapper = null;
        if (doToon) {
            try {
                toonMapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TOON).build());
            } catch (Exception ignored) {}
        }

        out.println("=== JDogo Serialization & Deserialization Benchmark ===");
        out.println("=== JDogo 2.1 Multi-Format Competitive Benchmark ===");
        out.printf("Dataset Records: %,d | Warmup & Measurement: %,d iterations | Target Tokenizer: %s%n", rows, iterations, tokenizerArg);
        out.println("--------------------------------------------------------------------------------------------------");
        out.printf("%-18s | %-12s | %-14s | %-18s | %-18s%n",
                "Format", "Tokens", "Wire Bytes", "Encode Throughput", "Decode Throughput");
        out.println("--------------------------------------------------------------------------------------------------");

        StringBuilder reportSb = new StringBuilder();
        if (reportArg != null) {
            reportSb.append("# JDogo 2.1 Competitive Benchmark Report\n\n");
            reportSb.append(String.format("- Records: %,d\n- Target Tokenizer: %s\n\n", rows, tokenizerArg));
            reportSb.append("| Format | Tokens | Wire Bytes | Encode Throughput | Decode Throughput |\n");
            reportSb.append("|---|---|---|---|---|\n");
        }

        // 1. Minified JSON
        if (doJson) {
            String jsonEnc = jsonCompactMapper.encode(data);
            int jsonBytes = jsonEnc.getBytes(StandardCharsets.UTF_8).length;
            int jsonTokens = com.jdogo.ai.tokenizer.ModelTokenizer.countTokensForModel(jsonEnc, tokenizerArg).tokenCount();

            long t0 = System.nanoTime();
            for (int i = 0; i < iterations; i++) jsonCompactMapper.encode(data);
            long encNs = System.nanoTime() - t0;
            double encRps = ((double) rows * iterations) / (encNs / 1_000_000_000.0);

            long t1 = System.nanoTime();
            for (int i = 0; i < iterations; i++) jsonCompactMapper.decode(jsonEnc, Object.class);
            long decNs = System.nanoTime() - t1;
            double decRps = ((double) rows * iterations) / (decNs / 1_000_000_000.0);

            out.printf("%-18s | %-12d | %-14s | %,-18.0f | %,-18.0f%n",
                    "Minified JSON", jsonTokens, String.format("%,d B", jsonBytes), encRps, decRps);
            if (reportArg != null) {
                reportSb.append(String.format(Locale.US, "| Minified JSON | %,d | %,d B | %,.0f rec/s | %,.0f rec/s |\n",
                        jsonTokens, jsonBytes, encRps, decRps));
            }
        }

        // 2. TOON
        if (doToon && toonMapper != null) {
            try {
                String toonEnc = toonMapper.encode(data);
                int toonBytes = toonEnc.getBytes(StandardCharsets.UTF_8).length;
                int toonTokens = com.jdogo.ai.tokenizer.ModelTokenizer.countTokensForModel(toonEnc, tokenizerArg).tokenCount();

                long t0 = System.nanoTime();
                for (int i = 0; i < iterations; i++) toonMapper.encode(data);
                long encNs = System.nanoTime() - t0;
                double encRps = ((double) rows * iterations) / (encNs / 1_000_000_000.0);

                out.printf("%-18s | %-12d | %-14s | %,-18.0f | %-18s%n",
                        "TOON", toonTokens, String.format("%,d B", toonBytes), encRps, "N/A");
                if (reportArg != null) {
                    reportSb.append(String.format(Locale.US, "| TOON | %,d | %,d B | %,.0f rec/s | N/A |\n",
                            toonTokens, toonBytes, encRps));
                }
            } catch (Exception e) {
                out.printf("%-18s | Error: %s%n", "TOON", e.getMessage());
            }
        }

        // 3. JDogo
        if (doJdogo) {
            String jdogoEnc = DocCodec.encodeOptimized(data);
            int jdogoBytes = jdogoEnc.getBytes(StandardCharsets.UTF_8).length;
            int jdogoTokens = com.jdogo.ai.tokenizer.ModelTokenizer.countTokensForModel(jdogoEnc, tokenizerArg).tokenCount();

            long t0 = System.nanoTime();
            for (int i = 0; i < iterations; i++) DocCodec.encodeOptimized(data);
            long encNs = System.nanoTime() - t0;
            double encRps = ((double) rows * iterations) / (encNs / 1_000_000_000.0);

            long t1 = System.nanoTime();
            for (int i = 0; i < iterations; i++) DocCodec.decode(jdogoEnc);
            long decNs = System.nanoTime() - t1;
            double decRps = ((double) rows * iterations) / (decNs / 1_000_000_000.0);

            out.printf("%-18s | %-12d | %-14s | %,-18.0f | %,-18.0f%n",
                    "JDogo 2.1", jdogoTokens, String.format("%,d B", jdogoBytes), encRps, decRps);
            if (reportArg != null) {
                reportSb.append(String.format(Locale.US, "| JDogo 2.1 | %,d | %,d B | %,.0f rec/s | %,.0f rec/s |\n",
                        jdogoTokens, jdogoBytes, encRps, decRps));
            }
        }
        out.println("==================================================================================================");

        if (reportArg != null) {
            Files.writeString(Paths.get(reportArg), reportSb.toString(), StandardCharsets.UTF_8);
            out.printf("Report exported to: %s%n", reportArg);
        }
        return 0;
    }

    public static final long MAX_CLI_INPUT_BYTES = 50L * 1024 * 1024; // 50 MB limit

    /**
     * jdogo cost <file|-> --price-in USD --price-out USD [--price-cached USD] [--model M] [--calls N]
     *            [--output-tokens N] [--cache-hit 0..1] [--question TEXT]
     * Prices are USD per million tokens.
     */
    private static int executeCost(String[] args, PrintStream out, PrintStream err) throws Exception {
        String file = null, model = "gpt-4o-mini", question = "";
        Double in = null, outP = null, cached = null;
        long calls = 1_000_000;
        int outputTokens = 200;
        double hit = 0.0;
        for (int i = 1; i < args.length; i++) {
            String a = args[i];
            String v = i + 1 < args.length ? args[i + 1] : null;
            switch (a) {
                case "--model" -> { model = v; i++; }
                case "--price-in" -> { in = Double.parseDouble(v); i++; }
                case "--price-out" -> { outP = Double.parseDouble(v); i++; }
                case "--price-cached" -> { cached = Double.parseDouble(v); i++; }
                case "--calls" -> { calls = Long.parseLong(v.replace("_", "").replace(",", "")); i++; }
                case "--output-tokens" -> { outputTokens = Integer.parseInt(v); i++; }
                case "--cache-hit" -> { hit = Double.parseDouble(v); i++; }
                case "--question" -> { question = v; i++; }
                default -> {
                    if (a.startsWith("-") && !a.equals("-")) { err.println("Unknown option for cost: " + a); return 1; }
                    file = a;
                }
            }
        }
        if (in == null || outP == null) {
            err.println("Usage: jdogo cost <file|-> --price-in USD --price-out USD [--price-cached USD] [--model M] "
                    + "[--calls N] [--output-tokens N] [--cache-hit 0..1] [--question TEXT]   (prices per 1M tokens)");
            return 1;
        }
        Object data = jsonMapper.readValue(readInput(file), Object.class);
        var pricing = new com.jdogo.ai.CostEstimator.Pricing(in, outP, cached == null ? in : cached);
        var traffic = new com.jdogo.ai.CostEstimator.Traffic(calls, question, outputTokens, hit);
        var e = com.jdogo.ai.CostEstimator.estimate(data, model, pricing, traffic);
        out.println("=== JDogo cost estimate ===");
        out.printf(Locale.US, "Model %s | %,d calls/month | %d output tokens/call | cache hit %.0f%%%n", model, calls, outputTokens, hit * 100);
        out.printf(Locale.US, "%-11s %14s %12s %16s%n", "Format", "Input tok/call", "$/call", "$/month");
        for (var sd : new com.jdogo.ai.CostEstimator.Side[]{e.json(), e.jdogo()}) {
            out.printf(Locale.US, "%-11s %,14d %12.6f %,16.2f%n", sd.format(), sd.prefixTokens() + sd.questionTokens(), sd.costPerCall(), sd.monthlyCost());
        }
        out.printf(Locale.US, "Saving: $%,.2f/month (%.1f%% of the bill, %.1f%% of input tokens)%n",
                e.monthlySavings(), e.savingsPercent(), e.inputTokenSavingsPercent());
        out.println("Output tokens are assumed equal for both formats; the saving is on input tokens.");
        return 0;
    }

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
            out.println("JDogo MCP Server & Optimization Proxy");
            out.println("Usage:");
            out.println("  jdogo mcp [start]              Start Model Context Protocol (MCP) stdio server for Claude/Cursor");
            out.println("  jdogo mcp proxy [options] -- <server command> [args...]");
            out.println("                                 Transparently proxy and optimize any MCP server's tool outputs");
            return 0;
        }
        if (args.length > 1 && args[1].equals("proxy")) {
            String[] proxyArgs = Arrays.copyOfRange(args, 2, args.length);
            for (String a : proxyArgs) {
                if ("-h".equals(a) || "--help".equals(a) || "help".equals(a)) {
                    com.jdogo.mcp.proxy.McpProxy.printProxyHelp(out);
                    return 0;
                }
            }
            return com.jdogo.mcp.proxy.McpProxy.runCli(proxyArgs, System.in, System.out, err);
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
        out.println("          [-r|--readable]          Readable JDogo: full keys and values, no deltas or ditto marks");
        out.println("  decode <file|->                 Decode JDogo format back into standard JSON");
        out.println("  tokens <file|->                 Analyze token savings and compression ratio");
        out.println("  diff <file1.json> <file2.json>  Compute atomic context delta mutations between two states");
        out.println("  schema <file|->                 Infer JDogo schema types from JSON document or array");
        out.println("  validate <file|->               Validate structure and column alignment of JDogo document");
        out.println("  benchmark <file|->              Benchmark encode/decode throughput and footprint");
        out.println("  mcp [start]                     Start Model Context Protocol (MCP) stdio server for Claude/Cursor");
        out.println("  mcp proxy [options] -- <cmd...> Transparently proxy and optimize another MCP server");
        out.println("  cost <file|-> --price-in USD --price-out USD [--calls N] [--cache-hit 0..1] ...");
        out.println("                                  Estimate the monthly bill: JSON vs JDogo AUTO (prices per 1M tokens)");
        out.println("  help, -h, --help                Show this help message");
    }
}
