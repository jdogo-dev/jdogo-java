package com.jdogo.jackson;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.core.lexer.StringEscapeUtils;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.*;

/**
 * High-performance bidirectional converter between Jackson's JsonNode tree
 * and JDogo Compact or Typed wire representations.
 */
public class JDogoTreeCodec {

    private final ObjectMapper objectMapper;
    private final JDogoConfig config;

    public JDogoTreeCodec() {
        this(new ObjectMapper(), JDogoConfig.defaults());
    }

    public JDogoTreeCodec(ObjectMapper objectMapper) {
        this(objectMapper, JDogoConfig.defaults());
    }

    public JDogoTreeCodec(ObjectMapper objectMapper, JDogoConfig config) {
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.config = config != null ? config : JDogoConfig.defaults();
    }

    /**
     * Converts a JsonNode tree into JDogo wire format.
     */
    public String toJDogo(JsonNode node) {
        return toJDogo(node, config.getFormatMode());
    }

    public String toJDogo(JsonNode node, FormatMode mode) {
        if (node == null || node.isNull()) {
            return "null";
        }

        if (node.isArray()) {
            ArrayNode arrayNode = (ArrayNode) node;
            if (arrayNode.isEmpty()) {
                return mode == FormatMode.TYPED ? "!JDOGO/2 @mode TYPED @list empty\n" : "@list empty\n";
            }

            JsonNode first = arrayNode.get(0);
            if (first.isObject()) {
                // Tabular compaction
                List<String> fieldNames = new ArrayList<>();
                first.fieldNames().forEachRemaining(fieldNames::add);

                StringBuilder sb = new StringBuilder();
                if (mode == FormatMode.TYPED) {
                    sb.append("!JDOGO/2 @mode TYPED @fields ");
                    for (int i = 0; i < fieldNames.size(); i++) {
                        if (i > 0) sb.append("|");
                        sb.append(fieldNames.get(i)).append(":str");
                    }
                    sb.append("\n");
                } else {
                    sb.append("@").append(String.join(",", fieldNames)).append("\n");
                }

                for (int r = 0; r < arrayNode.size(); r++) {
                    if (r > 0) sb.append("\n");
                    JsonNode row = arrayNode.get(r);
                    for (int c = 0; c < fieldNames.size(); c++) {
                        if (c > 0) sb.append("|");
                        JsonNode val = row.get(fieldNames.get(c));
                        sb.append(formatJsonNodeValue(val));
                    }
                }
                return sb.toString();
            } else {
                // Primitive array
                StringBuilder sb = new StringBuilder();
                sb.append("[");
                for (int i = 0; i < arrayNode.size(); i++) {
                    if (i > 0) sb.append(",");
                    sb.append(formatJsonNodeValue(arrayNode.get(i)));
                }
                sb.append("]");
                return sb.toString();
            }
        } else if (node.isObject()) {
            List<String> fieldNames = new ArrayList<>();
            node.fieldNames().forEachRemaining(fieldNames::add);

            StringBuilder sb = new StringBuilder();
            sb.append("@").append(String.join(",", fieldNames)).append("\n");
            for (int i = 0; i < fieldNames.size(); i++) {
                if (i > 0) sb.append("|");
                sb.append(formatJsonNodeValue(node.get(fieldNames.get(i))));
            }
            return sb.toString();
        } else {
            return formatJsonNodeValue(node);
        }
    }

    /**
     * Parses JDogo wire payload back into a Jackson JsonNode tree.
     */
    public JsonNode fromJDogo(String payload) throws Exception {
        if (payload == null || payload.isBlank() || "null".equals(payload)) {
            return objectMapper.nullNode();
        }

        BufferedReader br = new BufferedReader(new StringReader(payload));
        String firstLine = br.readLine();
        if (firstLine == null) return objectMapper.nullNode();

        // Check if primitive list
        if (firstLine.startsWith("[") && firstLine.endsWith("]")) {
            String inner = firstLine.substring(1, firstLine.length() - 1);
            ArrayNode arr = objectMapper.createArrayNode();
            if (inner.isBlank()) return arr;
            for (String tok : inner.split(",")) {
                arr.add(StringEscapeUtils.unescape(tok.trim()));
            }
            return arr;
        }

        String[] headers;
        if (firstLine.startsWith("!JDOGO/2 @mode TYPED")) {
            int fieldsIdx = firstLine.indexOf("@fields ");
            if (fieldsIdx != -1) {
                String[] specs = firstLine.substring(fieldsIdx + 8).trim().split("\\|");
                headers = new String[specs.length];
                for (int i = 0; i < specs.length; i++) {
                    int colon = specs[i].indexOf(':');
                    headers[i] = (colon != -1) ? specs[i].substring(0, colon) : specs[i];
                }
            } else {
                headers = new String[0];
            }
        } else if (firstLine.startsWith("@")) {
            headers = firstLine.substring(1).split(",");
        } else {
            return objectMapper.readTree(payload);
        }

        List<String> rows = new ArrayList<>();
        String line;
        while ((line = br.readLine()) != null) {
            if (!line.isBlank()) rows.add(line);
        }

        if (rows.size() == 1 && !firstLine.contains("@fields")) {
            // Check if single object or collection
            // If the query was an array, return ArrayNode; else ObjectNode
        }

        ArrayNode arrayNode = objectMapper.createArrayNode();
        for (String row : rows) {
            ObjectNode obj = objectMapper.createObjectNode();
            String[] cols = row.split("\\|", -1);
            for (int i = 0; i < headers.length && i < cols.length; i++) {
                String val = StringEscapeUtils.unescape(cols[i]);
                if ("~".equals(val) || "null".equals(val)) {
                    obj.putNull(headers[i]);
                } else if ("true".equalsIgnoreCase(val) || "false".equalsIgnoreCase(val)) {
                    obj.put(headers[i], Boolean.parseBoolean(val));
                } else {
                    try {
                        if (val.contains(".")) {
                            obj.put(headers[i], Double.parseDouble(val));
                        } else {
                            obj.put(headers[i], Long.parseLong(val));
                        }
                    } catch (NumberFormatException ignored) {
                        obj.put(headers[i], val);
                    }
                }
            }
            arrayNode.add(obj);
        }

        if (arrayNode.size() == 1 && !payload.contains("\n") || rows.size() == 1 && headers.length > 0) {
            // If only 1 row was returned from a single object conversion
            return arrayNode.get(0);
        }

        return arrayNode;
    }

    private String formatJsonNodeValue(JsonNode node) {
        if (node == null || node.isNull()) return "~";
        if (node.isTextual()) return StringEscapeUtils.escape(node.asText());
        if (node.isNumber()) return node.asText();
        if (node.isBoolean()) return String.valueOf(node.asBoolean());
        return StringEscapeUtils.escape(node.toString());
    }

    public ObjectMapper getObjectMapper() {
        return objectMapper;
    }
}
