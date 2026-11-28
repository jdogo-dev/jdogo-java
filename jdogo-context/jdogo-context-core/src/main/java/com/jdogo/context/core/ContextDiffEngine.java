package com.jdogo.context.core;

import java.util.*;

public final class ContextDiffEngine {

    private ContextDiffEngine() {}

    public static ContextDelta diff(ContextSnapshot baseSnapshot, Map<String, Object> newState) {
        long baseVersion = baseSnapshot.getVersion();
        long targetVersion = baseVersion + 1;
        String contextId = baseSnapshot.getContextId();
        String tenantId = baseSnapshot.getTenantId();

        Map<String, Object> oldState = baseSnapshot.getState();
        List<DeltaMutation> mutations = new ArrayList<>();
        computeDeepDiff("", oldState, newState, mutations);

        return new ContextDelta(contextId, tenantId, baseVersion, targetVersion, mutations);
    }

    @SuppressWarnings("unchecked")
    private static void computeDeepDiff(String prefix, Map<String, Object> oldMap, Map<String, Object> newMap, List<DeltaMutation> mutations) {
        if (oldMap == null) oldMap = Collections.emptyMap();
        if (newMap == null) newMap = Collections.emptyMap();

        // Check modified or added keys
        for (Map.Entry<String, Object> entry : newMap.entrySet()) {
            String key = entry.getKey();
            String fullPath = ContextWire.childPath(prefix, key);
            Object newVal = entry.getValue();

            if (!oldMap.containsKey(key)) {
                mutations.add(DeltaMutation.add(fullPath, newVal));
            } else {
                Object oldVal = oldMap.get(key);
                if (oldVal instanceof Map<?, ?> oldSub && newVal instanceof Map<?, ?> newSub) {
                    computeDeepDiff(fullPath, (Map<String, Object>) oldSub, (Map<String, Object>) newSub, mutations);
                } else if (!ContextWire.encodeValue(oldVal).equals(ContextWire.encodeValue(newVal))) {
                    mutations.add(DeltaMutation.set(fullPath, newVal));
                }
            }
        }

        // Check removed keys
        for (String oldKey : oldMap.keySet()) {
            if (!newMap.containsKey(oldKey)) {
                String fullPath = ContextWire.childPath(prefix, oldKey);
                mutations.add(DeltaMutation.remove(fullPath));
            }
        }
    }
}
