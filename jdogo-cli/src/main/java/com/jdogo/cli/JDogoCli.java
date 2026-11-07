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

    private static String readInput(String source) throws IOException {
        if (source == null || source.equals("-")) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = System.in.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return baos.toString(StandardCharsets.UTF_8);
        } else {
            return Files.readString(Paths.get(source), StandardCharsets.UTF_8);
        }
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
        out.println("  help, -h, --help                Show this help message");
    }
}
