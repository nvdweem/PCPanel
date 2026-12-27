package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

/** GitHub answers a refused request with an object instead of the list of releases. */
class VersionCheckerRefusalTest {
    @Test
    void saysWhenTheRequestLimitIsLifted() {
        assertEquals("GitHub's hourly request limit for this internet connection is reached; it is lifted at 01:30.", VersionChecker.refusal(403, "0", "5400", ZoneOffset.UTC));
        assertEquals("GitHub's hourly request limit for this internet connection is reached.", VersionChecker.refusal(429, null, null, ZoneOffset.UTC));
    }

    @Test
    void anythingElseIsNamedByItsStatus() {
        assertEquals("GitHub returned HTTP 403.", VersionChecker.refusal(403, "12", "5400", ZoneOffset.UTC));
        assertEquals("GitHub returned HTTP 503.", VersionChecker.refusal(503, null, null, ZoneOffset.UTC));
        assertNull(VersionChecker.refusal(200, "0", "5400", ZoneOffset.UTC));
    }
}
