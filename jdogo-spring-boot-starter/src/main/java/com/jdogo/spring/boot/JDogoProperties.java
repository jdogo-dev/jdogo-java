package com.jdogo.spring.boot;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code jdogo.*}, for example {@code jdogo.max-depth=32} or {@code jdogo.format-mode=typed}.
 */
@ConfigurationProperties(prefix = "jdogo")
public class JDogoProperties {

    private FormatMode formatMode = FormatMode.COMPACT;
    private boolean prettyPrint = false;
    private int maxDepth = JDogoConfig.DEFAULT_MAX_DEPTH;
    private int maxCollectionSize = JDogoConfig.DEFAULT_MAX_COLLECTION_SIZE;
    private long maxPayloadBytes = JDogoConfig.DEFAULT_MAX_PAYLOAD_BYTES;
    private boolean referenceTracking = false;
    private boolean strictTypeValidation = true;
    private boolean timeDeltas = false;
    private final Http http = new Http();

    /** {@code jdogo.http.enabled}: add the JDogo message converter to Spring MVC (default true). */
    public static class Http {
        private boolean enabled = true;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
    }

    public Http getHttp() { return http; }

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

    /**
     * {@code jdogo.time-deltas}: the HTTP converter writes compact responses with columns of UTC timestamps as
     * {@code +t} / {@code +t3} differences (spec 2.2; readers before JDogo 2.3 reject them). Default false.
     * Typed responses ({@code application/jdogo+typed}) are written without them.
     */
    public boolean isTimeDeltas() { return timeDeltas; }
    public void setTimeDeltas(boolean timeDeltas) { this.timeDeltas = timeDeltas; }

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
