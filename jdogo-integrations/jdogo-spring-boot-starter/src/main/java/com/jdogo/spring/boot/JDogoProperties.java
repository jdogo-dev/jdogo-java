package com.jdogo.spring.boot;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;

public class JDogoProperties {

    private FormatMode formatMode = FormatMode.COMPACT;
    private boolean prettyPrint = false;
    private int maxDepth = JDogoConfig.DEFAULT_MAX_DEPTH;
    private int maxCollectionSize = JDogoConfig.DEFAULT_MAX_COLLECTION_SIZE;
    private long maxPayloadBytes = JDogoConfig.DEFAULT_MAX_PAYLOAD_BYTES;
    private boolean referenceTracking = false;
    private boolean strictTypeValidation = true;

    public FormatMode getFormatMode() { return formatMode; }
    public void setFormatMode(FormatMode formatMode) { this.formatMode = formatMode; }

    public boolean isPrettyPrint() { return prettyPrint; }
    public void setPrettyPrint(boolean prettyPrint) { this.prettyPrint = prettyPrint; }

    public int getMaxDepth() { return maxDepth; }
    public void setMaxDepth(int maxDepth) { this.maxDepth = maxDepth; }

    public int getMaxCollectionSize() { return maxCollectionSize; }
    public void setMaxCollectionSize(int maxCollectionSize) { this.maxCollectionSize = maxCollectionSize; }

    public long getMaxPayloadBytes() { return maxPayloadBytes; }
    public void setMaxPayloadBytes(long maxPayloadBytes) { this.maxPayloadBytes = maxPayloadBytes; }

    public boolean isReferenceTracking() { return referenceTracking; }
    public void setReferenceTracking(boolean referenceTracking) { this.referenceTracking = referenceTracking; }

    public boolean isStrictTypeValidation() { return strictTypeValidation; }
    public void setStrictTypeValidation(boolean strictTypeValidation) { this.strictTypeValidation = strictTypeValidation; }

    public JDogoConfig toConfig() {
        return JDogoConfig.builder()
                .formatMode(formatMode)
                .prettyPrint(prettyPrint)
                .maxDepth(maxDepth)
                .maxCollectionSize(maxCollectionSize)
                .maxPayloadBytes(maxPayloadBytes)
                .referenceTracking(referenceTracking)
                .strictTypeValidation(strictTypeValidation)
                .build();
    }
}
