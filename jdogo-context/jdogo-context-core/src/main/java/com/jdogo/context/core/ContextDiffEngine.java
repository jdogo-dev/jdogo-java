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

        // Check modified or added keys
        for (Map.Entry<String, Object> entry : newState.entrySet()) {
            String key = entry.getKey();
            Object newVal = entry.getValue();
            if (!oldState.containsKey(key)) {
                mutations.add(DeltaMutation.add(key, newVal));
            } else if (!Objects.equals(oldState.get(key), newVal)) {
                mutations.add(DeltaMutation.set(key, newVal));
            }
        }

        // Check removed keys
        for (String oldKey : oldState.keySet()) {
            if (!newState.containsKey(oldKey)) {
                mutations.add(DeltaMutation.remove(oldKey));
            }
        }

        return new ContextDelta(contextId, tenantId, baseVersion, targetVersion, mutations);
    }
}
