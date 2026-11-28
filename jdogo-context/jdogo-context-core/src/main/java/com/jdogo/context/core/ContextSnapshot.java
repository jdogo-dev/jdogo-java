package com.jdogo.context.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One version of a context's state.
 *
 * <pre>
 * !JDOGO/2 @mode SNAPSHOT @context session-42 @tenant acme @version 1 @time 1795788793538 @hash 9f2c…
 * user=ana
 * cart=[sku-1,sku-2]
 * @end
 * </pre>
 *
 * Values are JDogo inline values, so numbers, strings, lists and objects come back exactly. Reading checks
 * the {@code @hash} and the closing {@code @end}, so a truncated or altered snapshot is rejected.
 * See {@link ContextWire} for the rules.
 */
public final class ContextSnapshot {

    private final String contextId;
    private final String tenantId;
    private final long version;
    private final long timestamp;
    private final String stateHash;
    private final Map<String, Object> state;

    public ContextSnapshot(String contextId, String tenantId, long version, long timestamp, Map<String, Object> state) {
        this(contextId, tenantId, version, timestamp, null, state);
    }

    public ContextSnapshot(String contextId, String tenantId, long version, long timestamp, String stateHash, Map<String, Object> state) {
        this.contextId = ContextWire.checkId("contextId", Objects.requireNonNull(contextId, "contextId required"));
        this.tenantId = tenantId != null ? ContextWire.checkId("tenantId", tenantId) : "default";
        this.version = version;
        this.timestamp = timestamp;
        this.state = Collections.unmodifiableMap(new LinkedHashMap<>(state != null ? state : Collections.emptyMap()));
        this.stateHash = stateHash != null ? stateHash : ContextWire.hashState(this.state);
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
            sb.append(ContextWire.encodeKey(entry.getKey())).append('=')
              .append(ContextWire.encodeValue(entry.getValue())).append('\n');
        }
        sb.append("@end");
        return sb.toString();
    }

    public static ContextSnapshot fromWireFormat(String wire) {
        List<String> lines = ContextHeader.lines(wire);
        String header = lines.get(0);
        if (!header.startsWith("!JDOGO/2 @mode SNAPSHOT")) {
            throw new IllegalArgumentException("Not a JDogo SNAPSHOT: " + header);
        }
        String contextId = ContextHeader.attr(header, "@context");
        String tenantId = ContextHeader.attr(header, "@tenant");
        long version = ContextHeader.longAttr(header, "@version");
        long timestamp = ContextHeader.longAttr(header, "@time");
        String declaredHash = ContextHeader.attr(header, "@hash");

        List<String[]> entries = new ArrayList<>();
        Map<String, Object> state = new LinkedHashMap<>();
        for (String line : ContextHeader.body(lines)) {
            String[] kv = ContextWire.splitEntry(line);
            entries.add(kv);
            state.put(ContextWire.decodeKey(kv[0]), ContextWire.decodeValue(kv[1]));
        }
        String computed = ContextWire.hash(entries);
        if (declaredHash != null && !declaredHash.equalsIgnoreCase(computed)
                && !declaredHash.equalsIgnoreCase(legacyHash(entries))) {
            throw new IllegalArgumentException("Snapshot " + contextId + " v" + version + " failed its state hash check");
        }
        return new ContextSnapshot(contextId, tenantId, version, timestamp, ContextWire.hashState(state), state);
    }

    /** The hash of the state, as {@link #getStateHash()} reports it. */
    public static String computeHash(Map<String, Object> map) {
        return ContextWire.hashState(map);
    }

    /** Snapshots written before 2.1 hashed the raw text sorted as Java strings. */
    private static String legacyHash(List<String[]> entries) {
        List<String[]> sorted = new ArrayList<>(entries);
        sorted.sort((a, b) -> a[0].compareTo(b[0]));
        StringBuilder sb = new StringBuilder();
        for (String[] e : sorted) sb.append(e[0]).append('=').append(e[1]).append(';');
        return ContextWire.sha256Hex(sb.toString());
    }
}
