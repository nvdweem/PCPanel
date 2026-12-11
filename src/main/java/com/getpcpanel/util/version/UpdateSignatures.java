package com.getpcpanel.util.version;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Verifies the signed envelope a release publishes as {@link #ASSET_NAME}: a manifest payload, signatures over it, and
 * key endorsements.
 *
 * <pre>{
 *   "payload": "&lt;base64 of the manifest JSON&gt;",
 *   "signatures": [ { "key": "&lt;base64 SubjectPublicKeyInfo&gt;", "signature": "&lt;base64 Ed25519&gt;" } ],
 *   "endorsements": [ { "key": "&lt;new key&gt;", "endorsedBy": "&lt;key that vouches for it&gt;", "signature": "..." } ]
 * }</pre>
 *
 * <p>Keys are Ed25519 and are named by the SHA-256 of their SubjectPublicKeyInfo, lower-case hex ({@link #keyId}). A
 * key is trusted when it is pinned in the build ({@link UpdateSource#UPDATE_KEYS}), or when a trusted key endorsed it:
 * signed {@link #ENDORSEMENT_PREFIX} followed by the new key's id. Endorsements chain, so a release signed with a key
 * introduced years later still verifies on an install that only knows the first one, as long as every release carries
 * the chain (CI copies {@code packaging/update-keys/endorsements.json} into each envelope). A revoked key is never
 * trusted, pinned or endorsed, and endorses nothing. The payload is accepted when at least one signature over it is by
 * a trusted key.
 */
public final class UpdateSignatures {
    /** The release asset that carries the envelope. */
    public static final String ASSET_NAME = "pcpanel-update.json";
    /** What an endorsement signs, before the endorsed key's id: never valid JSON, so it cannot pass for a payload. */
    static final String ENDORSEMENT_PREFIX = "PCPanel update key endorsement v1\n";
    /** Every Ed25519 SubjectPublicKeyInfo starts with these 12 bytes and carries a 32-byte key. */
    private static final byte[] ED25519_SPKI_PREFIX = HexFormat.of().parseHex("302a300506032b6570032100");

    private UpdateSignatures() {
    }

    /** The envelope is malformed, or no trusted key signed it. */
    public static class UntrustedUpdateException extends Exception {
        public UntrustedUpdateException(String message) {
            super(message);
        }
    }

    /** Verify the envelope and return its payload, the manifest JSON. */
    public static byte[] verify(ObjectMapper mapper, byte[] envelope, Set<String> pinned, Set<String> revoked) throws UntrustedUpdateException {
        JsonNode root;
        try {
            root = mapper.readTree(envelope);
        } catch (Exception e) {
            throw new UntrustedUpdateException("The update manifest is not valid JSON.");
        }
        var payload = base64(root.path("payload"), "payload");

        var trusted = new HashSet<>(pinned);
        trusted.removeAll(revoked);
        // Apply endorsements until nothing changes, so their order in the file does not matter.
        var changed = true;
        while (changed) {
            changed = false;
            for (var endorsement : root.path("endorsements")) {
                var key = base64(endorsement.path("key"), "endorsed key");
                var by = base64(endorsement.path("endorsedBy"), "endorsing key");
                var keyId = keyId(key);
                if (trusted.contains(keyId) || revoked.contains(keyId) || !trusted.contains(keyId(by))) {
                    continue;
                }
                var message = (ENDORSEMENT_PREFIX + keyId).getBytes(StandardCharsets.US_ASCII);
                if (verifies(by, message, base64(endorsement.path("signature"), "endorsement signature"))) {
                    trusted.add(keyId);
                    changed = true;
                }
            }
        }

        for (var signature : root.path("signatures")) {
            var key = base64(signature.path("key"), "signing key");
            if (trusted.contains(keyId(key)) && verifies(key, payload, base64(signature.path("signature"), "signature"))) {
                return payload;
            }
        }
        throw new UntrustedUpdateException("The update is not signed with a PCPanel update key.");
    }

    /** SHA-256 of a SubjectPublicKeyInfo, lower-case hex: how {@link UpdateSource} names a key. */
    public static String keyId(byte[] subjectPublicKeyInfo) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(subjectPublicKeyInfo));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static boolean verifies(byte[] subjectPublicKeyInfo, byte[] message, byte[] signature) throws UntrustedUpdateException {
        if (subjectPublicKeyInfo.length != ED25519_SPKI_PREFIX.length + 32
                || !Arrays.equals(subjectPublicKeyInfo, 0, ED25519_SPKI_PREFIX.length, ED25519_SPKI_PREFIX, 0, ED25519_SPKI_PREFIX.length)) {
            return false; // only Ed25519 keys sign updates
        }
        try {
            PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(subjectPublicKeyInfo));
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(message);
            return verifier.verify(signature);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new UntrustedUpdateException("This build cannot check Ed25519 signatures: " + e.getMessage());
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] base64(JsonNode node, String what) throws UntrustedUpdateException {
        if (!node.isTextual()) {
            throw new UntrustedUpdateException("The update manifest has no " + what + ".");
        }
        try {
            return Base64.getDecoder().decode(node.asText());
        } catch (IllegalArgumentException e) {
            throw new UntrustedUpdateException("The update manifest's " + what + " is not base64.");
        }
    }
}
