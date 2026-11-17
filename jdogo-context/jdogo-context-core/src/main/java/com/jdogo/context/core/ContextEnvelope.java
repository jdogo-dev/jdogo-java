package com.jdogo.context.core;

import java.util.Objects;

/**
 * Standard cryptographic envelope encapsulating context state or deltas
 * along with deterministic payload digests and optional signature metadata.
 */
public final class ContextEnvelope {

    private final String formatVersion;
    private final String contextId;
    private final String tenantId;
    private final long version;
    private final String digestAlgorithm;
    private final String payloadDigest;
    private final String issuerId;
    private final String signatureAlgorithm;
    private final String signatureBytes;
    private final String payload;

    public ContextEnvelope(
            String formatVersion,
            String contextId,
            String tenantId,
            long version,
            String digestAlgorithm,
            String payloadDigest,
            String issuerId,
            String signatureAlgorithm,
            String signatureBytes,
            String payload
    ) {
        this.formatVersion = formatVersion != null ? formatVersion : "!JDOGO/2";
        this.contextId = Objects.requireNonNull(contextId, "contextId required");
        this.tenantId = tenantId != null ? tenantId : "default";
        this.version = version;
        this.digestAlgorithm = digestAlgorithm != null ? digestAlgorithm : "SHA-256";
        this.payloadDigest = Objects.requireNonNull(payloadDigest, "payloadDigest required");
        this.issuerId = issuerId;
        this.signatureAlgorithm = signatureAlgorithm;
        this.signatureBytes = signatureBytes;
        this.payload = Objects.requireNonNull(payload, "payload required");
    }

    public String getFormatVersion() { return formatVersion; }
    public String getContextId() { return contextId; }
    public String getTenantId() { return tenantId; }
    public long getVersion() { return version; }
    public String getDigestAlgorithm() { return digestAlgorithm; }
    public String getPayloadDigest() { return payloadDigest; }
    public String getIssuerId() { return issuerId; }
    public String getSignatureAlgorithm() { return signatureAlgorithm; }
    public String getSignatureBytes() { return signatureBytes; }
    public String getPayload() { return payload; }

    public boolean isSigned() {
        return signatureBytes != null && !signatureBytes.isBlank();
    }

    @Override
    public String toString() {
        return "ContextEnvelope{" +
                "contextId='" + contextId + '\'' +
                ", tenantId='" + tenantId + '\'' +
                ", version=" + version +
                ", digestAlgorithm='" + digestAlgorithm + '\'' +
                ", payloadDigest='" + payloadDigest + '\'' +
                ", isSigned=" + isSigned() +
                '}';
    }
}
