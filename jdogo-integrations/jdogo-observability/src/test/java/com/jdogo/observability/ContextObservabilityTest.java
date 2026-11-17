package com.jdogo.observability;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ContextObservabilityTest {

    @Test
    @DisplayName("Parses and formats W3C traceparent headers correctly")
    void testTraceContextLifecycle() {
        String original = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        ContextTraceContext ctx = ContextTraceContext.parseW3CTraceparent(original);

        assertThat(ctx).isNotNull();
        assertThat(ctx.version()).isEqualTo("00");
        assertThat(ctx.traceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(ctx.spanId()).isEqualTo("00f067aa0ba902b7");
        assertThat(ctx.traceFlags()).isEqualTo("01");
        assertThat(ctx.toW3CTraceparent()).isEqualTo(original);

        ContextTraceContext child = ctx.createChildSpan();
        assertThat(child.traceId()).isEqualTo(ctx.traceId());
        assertThat(child.spanId()).isNotEqualTo(ctx.spanId());
    }

    @Test
    @DisplayName("Aggregates token savings and execution metrics accurately")
    void testMetricsRecorder() {
        ContextMetricsRecorder recorder = new ContextMetricsRecorder.InMemoryMetricsRecorder();
        recorder.recordTokensSaved(1500);
        recorder.recordTokensSaved(2500);
        recorder.recordBytesSaved(4000);
        recorder.recordSnapshotProcessed();
        recorder.recordDeltaProcessed();
        recorder.recordDiffDurationNanos(5_000_000L); // 5ms
        recorder.recordPatchDurationNanos(2_000_000L); // 2ms

        ContextMetricsRecorder.MetricsSnapshot snap = recorder.snapshot();
        assertThat(snap.totalTokensSaved()).isEqualTo(4000L);
        assertThat(snap.totalBytesSaved()).isEqualTo(4000L);
        assertThat(snap.snapshotsProcessed()).isEqualTo(1L);
        assertThat(snap.deltasProcessed()).isEqualTo(1L);
        assertThat(snap.averageDiffDurationMs()).isEqualTo(5.0);
        assertThat(snap.averagePatchDurationMs()).isEqualTo(2.0);
    }
}
