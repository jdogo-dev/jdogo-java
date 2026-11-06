package com.jdogo.core.codec;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

public final class ReferenceTracker {

    private final boolean enabled;
    private final Map<Object, Integer> objectToId;
    private final Map<Integer, Object> idToObject;
    private int counter = 0;

    public ReferenceTracker(boolean enabled) {
        this.enabled = enabled;
        if (enabled) {
            this.objectToId = new IdentityHashMap<>();
            this.idToObject = new HashMap<>();
        } else {
            this.objectToId = null;
            this.idToObject = null;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Integer getId(Object obj) {
        if (!enabled || obj == null) return null;
        return objectToId.get(obj);
    }

    public int register(Object obj) {
        if (!enabled || obj == null) return -1;
        int id = ++counter;
        objectToId.put(obj, id);
        idToObject.put(id, obj);
        return id;
    }

    public void registerWithId(int id, Object obj) {
        if (!enabled || obj == null) return;
        idToObject.put(id, obj);
    }

    public Object resolve(int id) {
        if (!enabled) return null;
        return idToObject.get(id);
    }
}
