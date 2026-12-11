package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A build without a pinned update key refuses every update, so it must never ship. The key is made once with
 * {@code packaging/update-keys/new-key.sh}; see {@code packaging/update-keys/README.md}.
 */
class UpdateKeysPinnedTest {
    @Test
    void anUpdateKeyIsPinned() {
        assertFalse(UpdateSource.UPDATE_KEYS.isEmpty(), "UpdateSource.UPDATE_KEYS is empty, so this build would refuse every update. "
                + "Create the update key with packaging/update-keys/new-key.sh, pin its id there and store the private key "
                + "as the UPDATE_SIGNING_KEY Actions secret (packaging/update-keys/README.md).");
        for (var key : UpdateSource.UPDATE_KEYS) {
            assertTrue(key.matches("[0-9a-f]{64}"), "Not a key id (64 lower-case hex digits): " + key);
            assertFalse(UpdateSource.REVOKED_UPDATE_KEYS.contains(key), "Key " + key + " is pinned and revoked at once");
        }
    }
}
