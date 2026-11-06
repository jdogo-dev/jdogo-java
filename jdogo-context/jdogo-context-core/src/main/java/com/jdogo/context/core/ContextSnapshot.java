package com.jdogo.context.core;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

public final class ContextSnapshot {

    private final String contextId;
    private final String tenantId;
    private final long version;
    private final long timestamp;
    private final String stateHash;
    private final Map<String, Object> state;

    public ContextSnapshot(String contextId, String tenantId, long version, long timestamp, Map<String, Object> state) {
        this.contextId = Objects.requireNonNull(contextId, "contextId required");
        this.tenantId = tenantId != null ? tenantId : "default";
        this.version = version;
        this.timestamp = timestamp;
        this.state = Collections.unmodifiableMap(new LinkedHashMap<>(state != null ? state : Collections.emptyMap()));
        this.stateHash = computeHash(this.state);
    }

    public ContextSnapshot(String contextId, String tenantId, long version, long timestamp, String stateHash, Map<String, Object> state) {
        this.contextId = Objects.requireNonNull(contextId, "contextId required");
        this.tenantId = tenantId != null ? tenantId : "default";
        this.version = version;
        this.timestamp = timestamp;
        this.state = Collections.unmodifiableMap(new LinkedHashMap<>(state != null ? state : Collections.emptyMap()));
        this.stateHash = stateHash != null ? stateHash : computeHash(this.state);
    }

    public String getContextId() { return contextId; }
    public String getTenantId() { return tenantId; }
    public long getVersion() { return version; }
    public long getTimestamp() { return timestamp; }
    public String getStateHash() { return stateHash; }
    public Map<String, Object> getState() { return state; }

    public String toWireFormat() {
        StringBuilder sb = new StringBuilder();
        sb.append("!JDOGO/2 @mode SNAPSHOT @context ").append(contextId)
          .append(" @tenant ").append(tenantId)
          .append(" @version ").append(version)
          .append(" @time ").append(timestamp)
          .append(" @hash ").append(stateHash)
          .append("\n");

        for (Map.Entry<String, Object> entry : state.entrySet()) {
            sb.append(entry.getKey()).append("=").append(entry.getValue()).append("\n");
        }
        sb.append("@end");
        return sb.toString();
    }

    public static ContextSnapshot fromWireFormat(String wire) throws Exception {
        BufferedReader br = new BufferedReader(new StringReader(wire));
        String header = br.readLine();
        if (header == null || !header.startsWith("!JDOGO/2 @mode SNAPSHOT")) {
            throw new IllegalArgumentException("Not a valid JDogo SNAPSHOT wire payload: " + header);
        }

        String contextId = extractAnnotation(header, "@context");
        String tenantId = extractAnnotation(header, "@tenant");
        long version = Long.parseLong(extractAnnotation(header, "@version"));
        long timestamp = Long.parseLong(extractAnnotation(header, "@time"));
        String stateHash = extractAnnotation(header, "@hash");

        Map<String, Object> state = new LinkedHashMap<>();
        String line;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("@end")) break;
            int eq = line.indexOf('=');
            if (eq != -1) {
                state.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        }

        return new ContextSnapshot(contextId, tenantId, version, timestamp, stateHash, state);
    }

    public static String computeHash(Map<String, Object> map) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            List<String> keys = new ArrayList<>(map.keySet());
            Collections.sort(keys);
            StringBuilder sb = new StringBuilder();
            for (String k : keys) {
                sb.append(k).append("=").append(map.get(k)).append(";");
            }
            byte[] digest = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 unavailable", e);
        }
    }

    private static String extractAnnotation(String header, String annotation) {
        int idx = header.indexOf(annotation);
        if (idx == -1) return null;
        int start = idx + annotation.length();
        while (start < header.length() && header.charAt(start) == ' ') start++;
        int end = header.indexOf(' ', start);
        if (end == -1) end = header.length();
        return header.substring(start, end).trim();
    }
}
