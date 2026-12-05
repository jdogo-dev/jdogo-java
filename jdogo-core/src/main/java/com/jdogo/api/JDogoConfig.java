package com.jdogo.api;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public final class JDogoConfig {

    public static final int DEFAULT_MAX_DEPTH = 64;
    public static final int DEFAULT_MAX_COLLECTION_SIZE = 100_000;
    public static final long DEFAULT_MAX_PAYLOAD_BYTES = 50L * 1024 * 1024; // 50MB
    /** Characters a document may copy through constants, dictionaries, prefixes, suffixes and '^' (spec 2.3.2). */
    public static final long DEFAULT_MAX_EXPANSION = 50_000_000L;

    private final FormatMode formatMode;
    private final boolean prettyPrint;
    private final int maxDepth;
    private final int maxCollectionSize;
    private final long maxPayloadBytes;
    private final long maxExpansion;
    private final boolean referenceTracking;
    private final boolean strictTypeValidation;
    private final boolean preserveNullFields;
    private final Set<String> allowedPolymorphicPrefixes;

    private JDogoConfig(Builder builder) {
        this.formatMode = builder.formatMode;
        this.prettyPrint = builder.prettyPrint;
        this.maxDepth = builder.maxDepth;
        this.maxCollectionSize = builder.maxCollectionSize;
        this.maxPayloadBytes = builder.maxPayloadBytes;
        this.maxExpansion = builder.maxExpansion;
        this.referenceTracking = builder.referenceTracking;
        this.strictTypeValidation = builder.strictTypeValidation;
        this.preserveNullFields = builder.preserveNullFields;
        this.allowedPolymorphicPrefixes = Collections.unmodifiableSet(new HashSet<>(builder.allowedPolymorphicPrefixes));
    }

    public static JDogoConfig defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public FormatMode getFormatMode() {
        return formatMode;
    }

    public boolean isPrettyPrint() {
        return prettyPrint;
    }

    public int getMaxDepth() {
        return maxDepth;
    }

    public int getMaxCollectionSize() {
        return maxCollectionSize;
    }

    /** Characters a document may copy through constants, dictionaries, prefixes, suffixes and '^' (spec 2.3.2 section 8). */
    public long getMaxExpansion() {
        return maxExpansion;
    }

    public long getMaxPayloadBytes() {
        return maxPayloadBytes;
    }

    public boolean isReferenceTracking() {
        return referenceTracking;
    }

    public boolean isStrictTypeValidation() {
        return strictTypeValidation;
    }

    public boolean isPreserveNullFields() {
        return preserveNullFields;
    }

    public Set<String> getAllowedPolymorphicPrefixes() {
        return allowedPolymorphicPrefixes;
    }

    public static final class Builder {
        private FormatMode formatMode = FormatMode.COMPACT;
        private boolean prettyPrint = false;
        private int maxDepth = DEFAULT_MAX_DEPTH;
        private int maxCollectionSize = DEFAULT_MAX_COLLECTION_SIZE;
        private long maxPayloadBytes = DEFAULT_MAX_PAYLOAD_BYTES;
        private long maxExpansion = DEFAULT_MAX_EXPANSION;
        private boolean referenceTracking = false;
        private boolean strictTypeValidation = true;
        private boolean preserveNullFields = false;
        private final Set<String> allowedPolymorphicPrefixes = new HashSet<>();

        public Builder() {
            allowedPolymorphicPrefixes.add("java.");
            allowedPolymorphicPrefixes.add("com.jdogo.");
        }

        public Builder formatMode(FormatMode formatMode) {
            this.formatMode = formatMode;
            return this;
        }

        public Builder prettyPrint(boolean prettyPrint) {
            this.prettyPrint = prettyPrint;
            return this;
        }

        public Builder maxDepth(int maxDepth) {
            this.maxDepth = maxDepth;
            return this;
        }

        public Builder maxCollectionSize(int maxCollectionSize) {
            this.maxCollectionSize = maxCollectionSize;
            return this;
        }

        public Builder maxExpansion(long maxExpansion) {
            this.maxExpansion = maxExpansion;
            return this;
        }

        public Builder maxPayloadBytes(long maxPayloadBytes) {
            this.maxPayloadBytes = maxPayloadBytes;
            return this;
        }

        public Builder referenceTracking(boolean referenceTracking) {
            this.referenceTracking = referenceTracking;
            return this;
        }

        public Builder strictTypeValidation(boolean strictTypeValidation) {
            this.strictTypeValidation = strictTypeValidation;
            return this;
        }

        public Builder preserveNullFields(boolean preserveNullFields) {
            this.preserveNullFields = preserveNullFields;
            return this;
        }

        public Builder allowPolymorphicPrefix(String packagePrefix) {
            this.allowedPolymorphicPrefixes.add(packagePrefix);
            return this;
        }

        public JDogoConfig build() {
            return new JDogoConfig(this);
        }
    }
}
