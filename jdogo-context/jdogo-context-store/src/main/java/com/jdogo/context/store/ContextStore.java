package com.jdogo.context.store;

import com.jdogo.context.core.ContextSnapshot;

import java.util.List;
import java.util.Optional;

public interface ContextStore {

    void save(ContextSnapshot snapshot);

    Optional<ContextSnapshot> load(String tenantId, String contextId);

    Optional<ContextSnapshot> loadVersion(String tenantId, String contextId, long version);

    boolean delete(String tenantId, String contextId);

    List<String> listContexts(String tenantId);

    void clear();
}
