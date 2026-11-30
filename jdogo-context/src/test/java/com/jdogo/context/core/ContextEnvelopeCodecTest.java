package com.jdogo.context.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ContextEnvelopeCodecTest {

    @Test
    @DisplayName("Encodes and decodes unsigned ContextSnapshot envelope with valid digest")
    void testUnsignedSnapshotEnvelope() throws Exception {
        Map<String, Object> state = Map.of(
                "task_id", "task-900",
                "status", "IN_PROGRESS",
                "score", 98
        );
        ContextSnapshot snapshot = new ContextSnapshot("ctx-agent-1", "tenant-alpha", 1L, 1700000000L, state);

        String envelopeWire = ContextEnvelopeCodec.encode(snapshot, null, null, null);
        assertThat(envelopeWire).contains("!JDOGO/2 @mode ENVELOPE @context ctx-agent-1");
        assertThat(envelopeWire).contains("@digest SHA-256:");
        assertThat(envelopeWire).contains("---");
        assertThat(envelopeWire).contains("task_id=task-900");

        ContextEnvelope decoded = ContextEnvelopeCodec.decode(envelopeWire);
        assertThat(decoded.getContextId()).isEqualTo("ctx-agent-1");
        assertThat(decoded.getTenantId()).isEqualTo("tenant-alpha");
        assertThat(decoded.getVersion()).isEqualTo(1L);
        assertThat(decoded.isSigned()).isFalse();

        // Digest integrity check
        assertThat(ContextEnvelopeCodec.verifyDigest(decoded)).isTrue();
    }

    @Test
    @DisplayName("Encodes and decodes signed ContextSnapshot envelope with issuer and signature")
    void testSignedSnapshotEnvelope() throws Exception {
        Map<String, Object> state = Map.of("step", "final_review");
        ContextSnapshot snapshot = new ContextSnapshot("ctx-agent-2", "tenant-beta", 3L, 1700000000L, state);

        byte[] fakeSig = "mock-ed25519-signature-bytes".getBytes(StandardCharsets.UTF_8);
        String envelopeWire = ContextEnvelopeCodec.encode(snapshot, "agent-orchestrator-did", "Ed25519", fakeSig);

        assertThat(envelopeWire).contains("@signature Ed25519:agent-orchestrator-did:");

        ContextEnvelope decoded = ContextEnvelopeCodec.decode(envelopeWire);
        assertThat(decoded.isSigned()).isTrue();
        assertThat(decoded.getIssuerId()).isEqualTo("agent-orchestrator-did");
        assertThat(decoded.getSignatureAlgorithm()).isEqualTo("Ed25519");
        assertThat(ContextEnvelopeCodec.verifyDigest(decoded)).isTrue();
    }

    @Test
    @DisplayName("Detects tampering: modified payload fails digest verification")
    void testTamperDetectionFailsDigest() throws Exception {
        Map<String, Object> state = Map.of("salary", 100000);
        ContextSnapshot snapshot = new ContextSnapshot("ctx-hr", "tenant-secure", 1L, 1700000000L, state);

        String envelopeWire = ContextEnvelopeCodec.encode(snapshot, null, null, null);
        // Tamper with the wire format payload
        String tamperedWire = envelopeWire.replace("salary=100000", "salary=999999");

        ContextEnvelope decoded = ContextEnvelopeCodec.decode(tamperedWire);
        assertThat(ContextEnvelopeCodec.verifyDigest(decoded)).isFalse();
    }

    @Test
    @DisplayName("Encodes and decodes ContextDelta envelope")
    void testDeltaEnvelope() throws Exception {
        ContextDelta delta = new ContextDelta(
                "ctx-delta-1",
                "tenant-gamma",
                1L,
                2L,
                java.util.List.of(
                        DeltaMutation.add("new_key", "val"),
                        DeltaMutation.set("status", "DONE"),
                        DeltaMutation.remove("old_key")
                )
        );

        String wire = ContextEnvelopeCodec.encode(delta, "agent-worker-1", "Ed25519", "mock-sig".getBytes(StandardCharsets.UTF_8));
        assertThat(wire).contains("!JDOGO/2 @mode ENVELOPE @context ctx-delta-1");

        ContextEnvelope decoded = ContextEnvelopeCodec.decode(wire);
        assertThat(decoded.getContextId()).isEqualTo("ctx-delta-1");
        assertThat(decoded.getVersion()).isEqualTo(2L);
        assertThat(ContextEnvelopeCodec.verifyDigest(decoded)).isTrue();
    }
}
