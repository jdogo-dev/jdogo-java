package com.jdogo.context.core;

import java.time.Instant;
import java.util.*;

public class ContextEngine {

    public ContextSnapshot createSnapshot(String tenantId, String contextId, Map<String, Object> state) {
        long version = 1;
        long time = Instant.now().toEpochMilli();
        return new ContextSnapshot(contextId, tenantId, version, time, deepCopy(state));
    }

    public ContextDelta diff(ContextSnapshot baseSnapshot, Map<String, Object> newState) {
        return ContextDiffEngine.diff(baseSnapshot, newState);
    }

    public ContextSnapshot apply(ContextSnapshot baseSnapshot, ContextDelta delta) {
        if (delta.baseVersion() != baseSnapshot.getVersion()) {
            throw new IllegalStateException("Delta base version mismatch! Expected base " +
                    baseSnapshot.getVersion() + " but delta specifies base " + delta.baseVersion());
        }

        Map<String, Object> nextState = deepCopy(baseSnapshot.getState());
        for (DeltaMutation m : delta.mutations()) {
            applyMutation(nextState, m);
        }

        long nextVersion = delta.targetVersion();
        long nextTime = Instant.now().toEpochMilli();
        return new ContextSnapshot(baseSnapshot.getContextId(), baseSnapshot.getTenantId(), nextVersion, nextTime, nextState);
    }

    @SuppressWarnings("unchecked")
    private void applyMutation(Map<String, Object> state, DeltaMutation m) {
        String path = m.path();
        if (!path.contains(".")) {
            switch (m.type()) {
                case SET, ADD -> state.put(path, m.value());
                case REMOVE -> state.remove(path);
            }
            return;
        }

        String[] parts = path.split("\\.");
        Map<String, Object> curr = state;
        for (int i = 0; i < parts.length - 1; i++) {
            Object child = curr.get(parts[i]);
            if (!(child instanceof Map<?, ?>)) {
                Map<String, Object> newMap = new LinkedHashMap<>();
                curr.put(parts[i], newMap);
                curr = newMap;
            } else {
                Map<String, Object> copy = new LinkedHashMap<>((Map<String, Object>) child);
                curr.put(parts[i], copy);
                curr = copy;
            }
        }
        String leaf = parts[parts.length - 1];
        switch (m.type()) {
            case SET, ADD -> curr.put(leaf, m.value());
            case REMOVE -> curr.remove(leaf);
        }
    }

    public Object resolveReference(ContextSnapshot snapshot, String referencePath) {
        if (snapshot == null || referencePath == null) return null;
        if (referencePath.startsWith("@use ")) {
            referencePath = referencePath.substring(5).trim();
        }
        if (!referencePath.contains(".")) {
            return snapshot.getState().get(referencePath);
        }
        String[] parts = referencePath.split("\\.");
        Object curr = snapshot.getState();
        for (String part : parts) {
            if (curr instanceof Map<?, ?> m) {
                curr = m.get(part);
            } else {
                return null;
            }
        }
        return curr;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> deepCopy(Map<String, Object> original) {
        if (original == null) return new LinkedHashMap<>();
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : original.entrySet()) {
            if (e.getValue() instanceof Map<?, ?> m) {
                copy.put(e.getKey(), deepCopy((Map<String, Object>) m));
            } else if (e.getValue() instanceof List<?> l) {
                copy.put(e.getKey(), new ArrayList<>(l));
            } else {
                copy.put(e.getKey(), e.getValue());
            }
        }
        return copy;
    }
}
