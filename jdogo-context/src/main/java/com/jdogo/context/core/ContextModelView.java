package com.jdogo.context.core;

import java.util.List;
import java.util.Map;

/**
 * Snapshots and deltas for a model to read: the same content as the wire format, without the hashes, digests,
 * tenant and timestamps a model never needs, and with operations as words. In the wire form {@code ~} marks both a
 * replacement and a null ({@code ~eta=~}), which a model can read as "unchanged". Not a wire format: it cannot be
 * decoded or verified. Byte-identical to the Python and TypeScript SDKs.
 */
public final class ContextModelView {

    /** Explains {@link #format(List)}'s text to a model; put it before the context in a prompt. */
    public static final String INSTRUCTION =
            "Context: the SNAPSHOT lists the state, one field = value per line (objects in {}, lists in [], ~ inside them is "
            + "null). Each DELTA after it is applied in order: 'add path = value' adds a field, 'set path = value' replaces it, "
            + "'remove path' deletes it; a path names nested fields with dots, and null means the value is null.";

    private ContextModelView() {}

    /** Items are {@link ContextSnapshot}s and {@link ContextDelta}s, in order. */
    public static String format(List<?> items) {
        StringBuilder sb = new StringBuilder();
        for (Object it : items) {
            if (it instanceof ContextSnapshot s) {
                line(sb, "SNAPSHOT v" + s.getVersion());
                for (Map.Entry<String, Object> e : s.getState().entrySet()) line(sb, ContextWire.encodeKey(e.getKey()) + " = " + value(e.getValue()));
            } else if (it instanceof ContextDelta d) {
                line(sb, "DELTA v" + d.baseVersion() + " -> v" + d.targetVersion());
                for (DeltaMutation m : d.mutations()) {
                    if (m.type() == DeltaMutation.Type.REMOVE) line(sb, "remove " + m.path());
                    else line(sb, (m.type() == DeltaMutation.Type.ADD ? "add " : "set ") + m.path() + " = " + value(m.value()));
                }
            } else {
                throw new IllegalArgumentException("Not a snapshot or delta: " + (it == null ? "null" : it.getClass().getName()));
            }
        }
        return sb.toString();
    }

    private static void line(StringBuilder sb, String s) {
        if (sb.length() > 0) sb.append('\n');
        sb.append(s);
    }

    private static String value(Object v) {
        return v == null ? "null" : ContextWire.encodeValue(v);
    }
}
