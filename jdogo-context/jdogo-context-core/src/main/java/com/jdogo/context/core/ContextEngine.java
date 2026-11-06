package com.jdogo.context.core;

import java.time.Instant;
import java.util.*;

public class ContextEngine {

    public ContextSnapshot createSnapshot(String tenantId, String contextId, Map<String, Object> state) {
        long version = 1;
        long time = Instant.now().toEpochMilli();
        return new ContextSnapshot(contextId, tenantId, version, time, state);
    }

    public ContextDelta diff(ContextSnapshot baseSnapshot, Map<String, Object> newState) {
        return ContextDiffEngine.diff(baseSnapshot, newState);
    }

    public ContextSnapshot apply(ContextSnapshot baseSnapshot, ContextDelta delta) {
        if (delta.baseVersion() != baseSnapshot.getVersion()) {
            throw new IllegalStateException("Delta base version mismatch! Expected base " +
                    baseSnapshot.getVersion() + " but delta specifies base " + delta.baseVersion());
        }

        Map<String, Object> nextState = new LinkedHashMap<>(baseSnapshot.getState());
        for (DeltaMutation m : delta.mutations()) {
            switch (m.type()) {
                case SET, ADD -> nextState.put(m.path(), m.value());
                case REMOVE -> nextState.remove(m.path());
            }
        }

        long nextVersion = delta.targetVersion();
        long nextTime = Instant.now().toEpochMilli();
        return new ContextSnapshot(baseSnapshot.getContextId(), baseSnapshot.getTenantId(), nextVersion, nextTime, nextState);
    }

    public Object resolveReference(ContextSnapshot snapshot, String referencePath) {
        if (snapshot == null || referencePath == null) return null;
        if (referencePath.startsWith("@use ")) {
            referencePath = referencePath.substring(5).trim();
        }
        return snapshot.getState().get(referencePath);
    }
}
