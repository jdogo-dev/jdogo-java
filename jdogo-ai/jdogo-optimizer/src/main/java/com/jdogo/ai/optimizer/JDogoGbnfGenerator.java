package com.jdogo.ai.optimizer;

import com.jdogo.core.reflect.ClassDescriptor;
import com.jdogo.core.reflect.ClassIntrospector;
import com.jdogo.core.reflect.PropertyDescriptor;

import java.util.*;

/**
 * GBNF (GGML BNF) Grammar Generator for JDogo Documents.
 *
 * <p>Produces formal grammars for constrained decoding with local LLMs (e.g., {@code llama.cpp},
 * Ollama, vLLM, llama-server). Forces LLM inference to strictly follow valid JDogo tabular
 * syntax, completely eliminating hallucinations, syntax corruptions, and schema mismatches.
 */
public final class JDogoGbnfGenerator {

    private JDogoGbnfGenerator() {}

    /**
     * Generates a generic JDogo table grammar allowing arbitrary column names and typed cells.
     */
    public static String generateGenericGrammar() {
        return """
               root ::= header "\\n" rows "\\n"?
               header ::= "@" ident ("," ident)*
               rows ::= row ("\\n" row)*
               row ::= cell ("," cell)*
               cell ::= string | number | boolean | null-val | ""
               ident ::= [a-zA-Z_] [a-zA-Z0-9_]*
               string ::= [^,\\n\\r"~]+ | "\\"" ([^"\\\\\\r\\n] | "\\\\" [^\\r\\n])* "\\""
               number ::= "-"? [0-9]+ ("." [0-9]+)? ([eE] [+-]? [0-9]+)?
               boolean ::= "true" | "false"
               null-val ::= "~"
               """;
    }

    /**
     * Generates a GBNF grammar strictly constrained to the given column names.
     */
    public static String generateTableGrammar(List<String> columnNames) {
        if (columnNames == null || columnNames.isEmpty()) {
            return generateGenericGrammar();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("root ::= header \"\\n\" rows \"\\n\"?\n");

        // header rule
        sb.append("header ::= \"@");
        for (int i = 0; i < columnNames.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(escapeLiteral(columnNames.get(i)));
        }
        sb.append("\"\n");

        // rows rule
        sb.append("rows ::= row (\"\\n\" row)*\n");

        // row rule with N cells
        sb.append("row ::=");
        for (int i = 0; i < columnNames.size(); i++) {
            if (i > 0) sb.append(" \",\"");
            sb.append(" cell");
        }
        sb.append("\n");

        // primitive cell rules
        sb.append("""
               cell ::= string | number | boolean | null-val | ""
               string ::= [^,\\n\\r"~]+ | "\\"" ([^"\\\\\\r\\n] | "\\\\" [^\\r\\n])* "\\""
               number ::= "-"? [0-9]+ ("." [0-9]+)? ([eE] [+-]? [0-9]+)?
               boolean ::= "true" | "false"
               null-val ::= "~"
               """);

        return sb.toString();
    }

    /**
     * Generates a strictly typed GBNF grammar inferred from a Java Record or POJO class.
     * Each column's grammar rule enforces exact data types (integer, float, boolean, string).
     */
    public static String generateSchemaGrammar(Class<?> recordOrPojoClass) {
        ClassDescriptor desc = ClassIntrospector.describe(recordOrPojoClass);
        List<PropertyDescriptor> props = desc.getProperties();

        if (props.isEmpty()) {
            return generateGenericGrammar();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("root ::= header \"\\n\" rows \"\\n\"?\n");

        // Header
        sb.append("header ::= \"@");
        for (int i = 0; i < props.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(escapeLiteral(props.get(i).name()));
        }
        sb.append("\"\n");

        // Rows
        sb.append("rows ::= row (\"\\n\" row)*\n");

        // Row with typed cells
        sb.append("row ::=");
        for (int i = 0; i < props.size(); i++) {
            if (i > 0) sb.append(" \",\"");
            sb.append(" col-").append(props.get(i).name());
        }
        sb.append("\n");

        // Individual column rules
        Set<String> neededTypes = new HashSet<>();
        for (PropertyDescriptor prop : props) {
            String ruleName = "col-" + prop.name();
            String typeRule = mapTypeToRule(prop.type());
            neededTypes.add(typeRule);
            sb.append(ruleName).append(" ::= ").append(typeRule).append(" | \"~\" | \"\"\n");
        }

        // Shared type rules
        sb.append("\n# Primitive Type Definitions\n");
        if (neededTypes.contains("int-val")) {
            sb.append("int-val ::= \"-\"? [0-9]+\n");
        }
        if (neededTypes.contains("float-val")) {
            sb.append("float-val ::= \"-\"? [0-9]+ (\".\" [0-9]+)? ([eE] [+-]? [0-9]+)?\n");
        }
        if (neededTypes.contains("bool-val")) {
            sb.append("bool-val ::= \"true\" | \"false\"\n");
        }
        if (neededTypes.contains("str-val")) {
            sb.append("str-val ::= [^,\\n\\r\"~]+ | \"\\\"\" ([^\"\\\\\\r\\n] | \"\\\\\" [^\\r\\n])* \"\\\"\"\n");
        }

        return sb.toString();
    }

    private static String mapTypeToRule(Class<?> type) {
        if (type == int.class || type == Integer.class || type == long.class || type == Long.class
                || type == short.class || type == Short.class || type == byte.class || type == Byte.class) {
            return "int-val";
        }
        if (type == double.class || type == Double.class || type == float.class || type == Float.class
                || Number.class.isAssignableFrom(type)) {
            return "float-val";
        }
        if (type == boolean.class || type == Boolean.class) {
            return "bool-val";
        }
        return "str-val";
    }

    private static String escapeLiteral(String str) {
        return str.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
