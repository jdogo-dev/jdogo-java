package com.jdogo.context.core;

/**
 * Service Provider Interface (SPI) for external authorization platforms
 * (such as Autheto or Spring Security) to authorize context operations.
 */
@FunctionalInterface
public interface ContextAccessAuthorizer {

    /**
     * Evaluates whether the ambient security context is permitted to perform
     * the requested operation on the specified context boundary.
     *
     * @param tenantId              Target tenant identifier
     * @param contextId             Target context identifier
     * @param operation             Requested context operation (e.g. SNAPSHOT, DELTA, REFERENCE)
     * @param callerSecurityContext Ambient security context supplied by embedding application
     * @throws SecurityException    if authorization is rejected by policy
     */
    void authorizeAccess(
            String tenantId,
            String contextId,
            ContextOperation operation,
            Object callerSecurityContext
    );
}
