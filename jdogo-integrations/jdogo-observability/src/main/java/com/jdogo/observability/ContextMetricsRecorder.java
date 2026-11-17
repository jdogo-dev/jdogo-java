package com.jdogo.observability;

import java.util.concurrent.atomic.AtomicLong;

/**
 * High-performance semantic metrics recorder for tracking token savings,
 * wire byte reductions, and context delta latency.
 */
public interface ContextMetricsRecorder {

    void recordTokensSaved(long count);
    void recordBytesSaved(long count);
    void recordSnapshotProcessed();
    void recordDeltaProcessed();
    void recordDiffDurationNanos(long nanos);
    void recordPatchDurationNanos(long nanos);

    MetricsSnapshot snapshot();

    record MetricsSnapshot(
            long totalTokensSaved,
            long totalBytesSaved,
            long snapshotsProcessed,
            long deltasProcessed,
            long totalDiffDurationNanos,
            long totalPatchDurationNanos
    ) {
        public double averageDiffDurationMs() {
            return deltasProcessed > 0 ? (totalDiffDurationNanos / 1_000_000.0) / deltasProcessed : 0.0;
        }

        public double averagePatchDurationMs() {
            return deltasProcessed > 0 ? (totalPatchDurationNanos / 1_000_000.0) / deltasProcessed : 0.0;
        }
    }

    class InMemoryMetricsRecorder implements ContextMetricsRecorder {
        private final AtomicLong tokensSaved = new AtomicLong();
        private final AtomicLong bytesSaved = new AtomicLong();
        private final AtomicLong snapshotsCount = new AtomicLong();
        private final AtomicLong deltasCount = new AtomicLong();
        private final AtomicLong diffDurationNanos = new AtomicLong();
        private final AtomicLong patchDurationNanos = new AtomicLong();

        @Override
        public void recordTokensSaved(long count) {
            tokensSaved.addAndGet(count);
        }

        @Override
        public void recordBytesSaved(long count) {
            bytesSaved.addAndGet(count);
        }

        @Override
        public void recordSnapshotProcessed() {
            snapshotsCount.incrementAndGet();
        }

        @Override
        public void recordDeltaProcessed() {
            deltasCount.incrementAndGet();
        }

        @Override
        public void recordDiffDurationNanos(long nanos) {
            diffDurationNanos.addAndGet(nanos);
        }

        @Override
        public void recordPatchDurationNanos(long nanos) {
            patchDurationNanos.addAndGet(nanos);
        }

        @Override
        public MetricsSnapshot snapshot() {
            return new MetricsSnapshot(
                    tokensSaved.get(),
                    bytesSaved.get(),
                    snapshotsCount.get(),
                    deltasCount.get(),
                    diffDurationNanos.get(),
                    patchDurationNanos.get()
            );
        }
    }
}
