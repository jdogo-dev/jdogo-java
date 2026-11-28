package com.jdogo.context.core;

import java.util.*;

public record ContextDelta(
        String contextId,
        String tenantId,
        long baseVersion,
        long targetVersion,
        List<DeltaMutation> mutations
) {
    public ContextDelta {
        ContextWire.checkId("contextId", contextId);
        tenantId = tenantId != null ? ContextWire.checkId("tenantId", tenantId) : "default";
        mutations = Collections.unmodifiableList(new ArrayList<>(mutations));
    }

    public String toWireFormat() {
        StringBuilder sb = new StringBuilder();
        sb.append("!JDOGO/2 @mode DELTA @context ").append(contextId)
          .append(" @tenant ").append(tenantId)
          .append(" @base ").append(baseVersion)
          .append(" @version ").append(targetVersion)
          .append("\n");
        for (DeltaMutation m : mutations) {
            sb.append(m.toWireString()).append("\n");
        }
        sb.append("@end");
        return sb.toString();
    }

    public static ContextDelta fromWireFormat(String wire) {
        List<String> lines = ContextHeader.lines(wire);
        String header = lines.get(0);
        if (!header.startsWith("!JDOGO/2 @mode DELTA")) {
            throw new IllegalArgumentException("Not a JDogo DELTA: " + header);
        }
        List<DeltaMutation> list = new ArrayList<>();
        for (String line : ContextHeader.body(lines)) {
            list.add(DeltaMutation.fromWireString(line));
        }
        return new ContextDelta(ContextHeader.attr(header, "@context"), ContextHeader.attr(header, "@tenant"),
                ContextHeader.longAttr(header, "@base"), ContextHeader.longAttr(header, "@version"), list);
    }
}
