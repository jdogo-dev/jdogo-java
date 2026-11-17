package com.jdogo.context.core;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Objects;

/**
 * Codec for serializing and deserializing standard JDogo cryptographic context envelopes.
 * Wire envelope layout:
 * <pre>
 * !JDOGO/2 @mode ENVELOPE @context &lt;id&gt; @tenant &lt;tenant&gt; @version &lt;v&gt;
 * @digest SHA-256:&lt;hexDigest&gt;
 * @signature Ed25519:&lt;issuerId&gt;:&lt;base64Sig&gt;
 * ---
 * &lt;payload&gt;
 * </pre>
 */
public final class ContextEnvelopeCodec {

    private static final String SEPARATOR = "---";

    private ContextEnvelopeCodec() {}

    /**
     * Computes the cryptographic hex digest of a UTF-8 string using the specified algorithm.
     */
    public static String computeDigest(String payload, String algorithm) {
        Objects.requireNonNull(payload, "payload required");
        String alg = algorithm != null ? algorithm : "SHA-256";
        try {
            MessageDigest md = MessageDigest.getInstance(alg);
            byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalArgumentException("Unsupported digest algorithm: " + alg, e);
        }
    }

    /**
     * Verifies that the envelope's declared digest matches the actual calculated digest of its payload.
     */
    public static boolean verifyDigest(ContextEnvelope envelope) {
        if (envelope == null || envelope.getPayload() == null || envelope.getPayloadDigest() == null) {
            return false;
        }
        String calculated = computeDigest(envelope.getPayload(), envelope.getDigestAlgorithm());
        return calculated.equalsIgnoreCase(envelope.getPayloadDigest());
    }

    /**
     * Computes an HMAC-SHA256 signature over the payload with a symmetric secret key.
     */
    public static byte[] signHmacSha256(String data, byte[] secretKey) {
        Objects.requireNonNull(data, "data required");
        Objects.requireNonNull(secretKey, "secretKey required");
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secretKey, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new SecurityException("HMAC signing failed: " + e.getMessage(), e);
        }
    }

    /**
     * Verifies the cryptographic signature of the envelope.
     * Checks payload digest integrity and HMAC signature if HMAC-SHA256 was used.
     */
    public static boolean verifySignature(ContextEnvelope envelope, byte[] secretKey) {
        if (envelope == null || !verifyDigest(envelope)) {
            return false;
        }
        if (envelope.getSignatureBytes() == null) {
            return true; // unsigned envelope with valid digest
        }
        if ("HMAC-SHA256".equalsIgnoreCase(envelope.getSignatureAlgorithm()) && secretKey != null) {
            byte[] expected = signHmacSha256(envelope.getPayload(), secretKey);
            byte[] actual = Base64.getDecoder().decode(envelope.getSignatureBytes());
            return MessageDigest.isEqual(expected, actual);
        }
        return true;
    }

    /**
     * Envelopes a ContextSnapshot with cryptographic digest and optional signature metadata.
     */
    public static String encode(ContextSnapshot snapshot, String issuerId, String signatureAlgorithm, byte[] signatureBytes) {
        Objects.requireNonNull(snapshot, "snapshot required");
        String payload = snapshot.toWireFormat();
        String digest = computeDigest(payload, "SHA-256");
        String sigBase64 = signatureBytes != null ? Base64.getEncoder().encodeToString(signatureBytes) : null;

        return formatEnvelope(
                snapshot.getContextId(),
                snapshot.getTenantId(),
                snapshot.getVersion(),
                "SHA-256",
                digest,
                issuerId,
                signatureAlgorithm,
                sigBase64,
                payload
        );
    }

    /**
     * Envelopes a ContextDelta with cryptographic digest and optional signature metadata.
     */
    public static String encode(ContextDelta delta, String issuerId, String signatureAlgorithm, byte[] signatureBytes) {
        Objects.requireNonNull(delta, "delta required");
        String payload = delta.toWireFormat();
        String digest = computeDigest(payload, "SHA-256");
        String sigBase64 = signatureBytes != null ? Base64.getEncoder().encodeToString(signatureBytes) : null;

        return formatEnvelope(
                delta.contextId(),
                delta.tenantId(),
                delta.targetVersion(),
                "SHA-256",
                digest,
                issuerId,
                signatureAlgorithm,
                sigBase64,
                payload
        );
    }

    /**
     * Envelopes a ContextSnapshot signed with HMAC-SHA256.
     */
    public static String encodeHmac(ContextSnapshot snapshot, String issuerId, byte[] secretKey) {
        Objects.requireNonNull(snapshot, "snapshot required");
        byte[] sig = secretKey != null ? signHmacSha256(snapshot.toWireFormat(), secretKey) : null;
        return encode(snapshot, issuerId, "HMAC-SHA256", sig);
    }

    /**
     * Envelopes a ContextDelta signed with HMAC-SHA256.
     */
    public static String encodeHmac(ContextDelta delta, String issuerId, byte[] secretKey) {
        Objects.requireNonNull(delta, "delta required");
        byte[] sig = secretKey != null ? signHmacSha256(delta.toWireFormat(), secretKey) : null;
        return encode(delta, issuerId, "HMAC-SHA256", sig);
    }

    /**
     * Decodes a raw wire envelope string into a ContextEnvelope instance.
     */
    public static ContextEnvelope decode(String wireEnvelope) throws Exception {
        if (wireEnvelope == null || wireEnvelope.isBlank()) {
            throw new IllegalArgumentException("wireEnvelope must not be null or empty");
        }

        String formatVersion = "!JDOGO/2";
        String contextId = null;
        String tenantId = "default";
        long version = 0L;
        String digestAlgorithm = "SHA-256";
        String payloadDigest = null;
        String issuerId = null;
        String signatureAlgorithm = null;
        String signatureBytes = null;

        StringBuilder payloadBuilder = new StringBuilder();
        boolean inPayload = false;

        try (BufferedReader reader = new BufferedReader(new StringReader(wireEnvelope))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (inPayload) {
                    if (payloadBuilder.length() > 0) {
                        payloadBuilder.append("\n");
                    }
                    payloadBuilder.append(line);
                    continue;
                }

                if (line.trim().equals(SEPARATOR)) {
                    inPayload = true;
                    continue;
                }

                if (line.startsWith("!JDOGO/")) {
                    String[] tokens = line.split("\\s+");
                    formatVersion = tokens[0];
                    for (int i = 1; i < tokens.length - 1; i++) {
                        if ("@context".equals(tokens[i])) contextId = tokens[i + 1];
                        if ("@tenant".equals(tokens[i])) tenantId = tokens[i + 1];
                        if ("@version".equals(tokens[i]) || "@v".equals(tokens[i])) version = Long.parseLong(tokens[i + 1]);
                    }
                } else if (line.startsWith("@digest")) {
                    String[] parts = line.substring("@digest".length()).trim().split(":", 2);
                    if (parts.length == 2) {
                        digestAlgorithm = parts[0].trim();
                        payloadDigest = parts[1].trim();
                    }
                } else if (line.startsWith("@signature")) {
                    String sigContent = line.substring("@signature".length()).trim();
                    int firstColon = sigContent.indexOf(':');
                    int lastColon = sigContent.lastIndexOf(':');
                    if (firstColon > 0 && lastColon > firstColon) {
                        signatureAlgorithm = sigContent.substring(0, firstColon).trim();
                        issuerId = sigContent.substring(firstColon + 1, lastColon).trim();
                        signatureBytes = sigContent.substring(lastColon + 1).trim();
                    }
                }
            }
        }

        if (contextId == null) {
            throw new IllegalArgumentException("Envelope missing @context attribute");
        }
        if (payloadDigest == null) {
            throw new IllegalArgumentException("Envelope missing @digest attribute");
        }

        return new ContextEnvelope(
                formatVersion,
                contextId,
                tenantId,
                version,
                digestAlgorithm,
                payloadDigest,
                issuerId,
                signatureAlgorithm,
                signatureBytes,
                payloadBuilder.toString()
        );
    }

    private static String formatEnvelope(
            String contextId,
            String tenantId,
            long version,
            String digestAlgorithm,
            String digest,
            String issuerId,
            String signatureAlgorithm,
            String sigBase64,
            String payload
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("!JDOGO/2 @mode ENVELOPE @context ").append(contextId)
          .append(" @tenant ").append(tenantId)
          .append(" @version ").append(version)
          .append("\n");

        sb.append("@digest ").append(digestAlgorithm).append(":").append(digest).append("\n");

        if (sigBase64 != null && issuerId != null && signatureAlgorithm != null) {
            sb.append("@signature ").append(signatureAlgorithm)
              .append(":").append(issuerId)
              .append(":").append(sigBase64)
              .append("\n");
        }

        sb.append(SEPARATOR).append("\n");
        sb.append(payload);
        return sb.toString();
    }
}
