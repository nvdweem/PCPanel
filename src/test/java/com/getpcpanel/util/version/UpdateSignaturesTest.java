package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class UpdateSignaturesTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final byte[] PAYLOAD = "{\"format\":1}".getBytes(StandardCharsets.UTF_8);

    private final KeyPair a = ed25519();
    private final KeyPair b = ed25519();
    private final KeyPair c = ed25519();

    @Test
    void acceptsAPinnedKey() throws Exception {
        assertArrayEquals(PAYLOAD, verify(envelope(PAYLOAD, List.of(a), List.of()), Set.of(id(a)), Set.of()));
    }

    @Test
    void refusesAnUnknownKey() {
        assertRefused(envelope(PAYLOAD, List.of(b), List.of()), Set.of(id(a)), Set.of());
    }

    @Test
    void refusesWhenNothingIsPinned() {
        assertRefused(envelope(PAYLOAD, List.of(a), List.of()), Set.of(), Set.of());
    }

    @Test
    void refusesAChangedPayload() throws Exception {
        var envelope = MAPPER.readTree(envelope(PAYLOAD, List.of(a), List.of()));
        ((com.fasterxml.jackson.databind.node.ObjectNode) envelope).put("payload", Base64.getEncoder().encodeToString("{\"format\":2}".getBytes()));
        assertRefused(MAPPER.writeValueAsBytes(envelope), Set.of(id(a)), Set.of());
    }

    @Test
    void anyTrustedSignatureSuffices() throws Exception {
        verify(envelope(PAYLOAD, List.of(b, a), List.of()), Set.of(id(a)), Set.of());
    }

    /** An install that only knows A accepts a release signed with C once A endorsed B and B endorsed C. */
    @Test
    void followsAChainOfEndorsementsInAnyOrder() throws Exception {
        var endorsements = List.of(endorse(b, c), endorse(a, b));
        verify(envelope(PAYLOAD, List.of(c), endorsements), Set.of(id(a)), Set.of());
    }

    @Test
    void refusesAnEndorsementByAnUntrustedKey() {
        assertRefused(envelope(PAYLOAD, List.of(c), List.of(endorse(b, c))), Set.of(id(a)), Set.of());
    }

    @Test
    void refusesAForgedEndorsement() {
        // Signed by B but claiming to come from A.
        var forged = Map.of("key", spki(c), "endorsedBy", spki(a), "signature", sign(b, endorsementMessage(c)));
        assertRefused(envelope(PAYLOAD, List.of(c), List.of(forged)), Set.of(id(a)), Set.of());
    }

    @Test
    void anEndorsementSignatureIsNotAPayloadSignature() {
        // The signature A made to endorse B, presented as a signature by A over a payload.
        var message = endorsementMessage(b);
        var envelope = Map.of("payload", Base64.getEncoder().encodeToString(message),
                "signatures", List.of(Map.of("key", spki(a), "signature", sign(a, message))));
        // It verifies (it is A's signature over those bytes), but the bytes are no manifest.
        assertThrows(UpdateSignatures.UntrustedUpdateException.class,
                () -> UpdateManifest.parse(MAPPER, UpdateSignatures.verify(MAPPER, MAPPER.writeValueAsBytes(envelope), Set.of(id(a)), Set.of())));
    }

    @Test
    void aRevokedKeyIsNeitherTrustedNorTrustedToEndorse() {
        assertRefused(envelope(PAYLOAD, List.of(a), List.of()), Set.of(id(a)), Set.of(id(a)));
        assertRefused(envelope(PAYLOAD, List.of(b), List.of(endorse(a, b))), Set.of(id(a)), Set.of(id(b)));
        assertRefused(envelope(PAYLOAD, List.of(c), List.of(endorse(a, b), endorse(b, c))), Set.of(id(a)), Set.of(id(b)));
    }

    @Test
    void ignoresKeysThatAreNotEd25519() throws Exception {
        var rsa = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        var spki = Base64.getEncoder().encodeToString(rsa.getPublic().getEncoded());
        var envelope = Map.of("payload", Base64.getEncoder().encodeToString(PAYLOAD),
                "signatures", List.of(Map.of("key", spki, "signature", "AAAA")));
        assertRefused(MAPPER.writeValueAsBytes(envelope), Set.of(UpdateSignatures.keyId(rsa.getPublic().getEncoded())), Set.of());
    }

    @Test
    void refusesMalformedEnvelopes() {
        assertRefused("not json".getBytes(), Set.of(id(a)), Set.of());
        assertRefused("{}".getBytes(), Set.of(id(a)), Set.of());
        assertRefused("{\"payload\":\"%%%\"}".getBytes(), Set.of(id(a)), Set.of());
    }

    @Test
    void manifestIsTiedToItsRelease() throws Exception {
        var manifest = UpdateManifest.parse(MAPPER, ("{\"format\":1,\"repository\":\"" + UpdateSource.GITHUB_REPO
                + "\",\"tag\":\"v2.7.0\",\"version\":\"2.7.0\",\"files\":{\"a\":\"AB\"},\"flatpak\":{}}").getBytes());
        manifest.requireRelease("v2.7.0");
        assertThrows(UpdateSignatures.UntrustedUpdateException.class, () -> manifest.requireRelease("v2.6.0"));
        assertTrue("ab".equals(manifest.sha256("a")));

        var otherRepo = UpdateManifest.parse(MAPPER, "{\"format\":1,\"repository\":\"someone/else\",\"tag\":\"v2.7.0\"}".getBytes());
        assertThrows(UpdateSignatures.UntrustedUpdateException.class, () -> otherRepo.requireRelease("v2.7.0"));
    }

    private static byte[] verify(byte[] envelope, Set<String> pinned, Set<String> revoked) throws Exception {
        return UpdateSignatures.verify(MAPPER, envelope, pinned, revoked);
    }

    private static void assertRefused(byte[] envelope, Set<String> pinned, Set<String> revoked) {
        assertThrows(UpdateSignatures.UntrustedUpdateException.class, () -> verify(envelope, pinned, revoked));
    }

    static byte[] envelope(byte[] payload, List<KeyPair> signers, List<Map<String, String>> endorsements) {
        var signatures = new ArrayList<Map<String, String>>();
        for (var signer : signers) {
            signatures.add(Map.of("key", spki(signer), "signature", sign(signer, payload)));
        }
        try {
            return MAPPER.writeValueAsBytes(Map.of("payload", Base64.getEncoder().encodeToString(payload),
                    "signatures", signatures, "endorsements", endorsements));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static Map<String, String> endorse(KeyPair by, KeyPair key) {
        return Map.of("key", spki(key), "endorsedBy", spki(by), "signature", sign(by, endorsementMessage(key)));
    }

    private static byte[] endorsementMessage(KeyPair key) {
        return (UpdateSignatures.ENDORSEMENT_PREFIX + id(key)).getBytes(StandardCharsets.US_ASCII);
    }

    static String id(KeyPair key) {
        return UpdateSignatures.keyId(key.getPublic().getEncoded());
    }

    private static String spki(KeyPair key) {
        return Base64.getEncoder().encodeToString(key.getPublic().getEncoded());
    }

    static String sign(KeyPair key, byte[] message) {
        try {
            var signature = Signature.getInstance("Ed25519");
            signature.initSign(key.getPrivate());
            signature.update(message);
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static KeyPair ed25519() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
