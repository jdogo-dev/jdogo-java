package com.jdogo.context.core;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.*;

public record ContextDelta(
        String contextId,
        String tenantId,
        long baseVersion,
        long targetVersion,
        List<DeltaMutation> mutations
) {
    public ContextDelta {
        mutations = Collections.unmodifiableList(new ArrayList<>(mutations));
    }

    public String toWireFormat() {
        StringBuilder sb = new StringBuilder();
        sb.append("!JDOGO/2 @mode DELTA @context ").append(contextId)
          .append(" @tenant ").append(tenantId != null ? tenantId : "default")
          .append(" @base ").append(baseVersion)
          .append(" @version ").append(targetVersion)
          .append("\n");

        for (DeltaMutation m : mutations) {
            sb.append(m.toWireString()).append("\n");
        }
        sb.append("@end");
        return sb.toString();
    }

    public static ContextDelta fromWireFormat(String wire) throws Exception {
        BufferedReader br = new BufferedReader(new StringReader(wire));
        String header = br.readLine();
        if (header == null || !header.startsWith("!JDOGO/2 @mode DELTA")) {
            throw new IllegalArgumentException("Not a valid JDogo DELTA wire payload: " + header);
        }

        String contextId = extractAnnotation(header, "@context");
        String tenantId = extractAnnotation(header, "@tenant");
        long baseVersion = Long.parseLong(extractAnnotation(header, "@base"));
        long targetVersion = Long.parseLong(extractAnnotation(header, "@version"));

        List<DeltaMutation> list = new ArrayList<>();
        String line;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("@end")) break;
            list.add(DeltaMutation.fromWireString(line));
        }

        return new ContextDelta(contextId, tenantId, baseVersion, targetVersion, list);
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
