package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class DiscussionLinksTest {
    @Test
    void aSmallFileGoesInTheBody() {
        var link = DiscussionLinks.share("Everyday mixer", "a mixer", "{\"id\":\"x\"}");

        var url = URLDecoder.decode(link.url(), StandardCharsets.UTF_8);
        assertTrue(url.startsWith("https://github.com/nvdweem/PCPanel/discussions/new?category=" + DiscussionLinks.CATEGORY), url);
        assertTrue(url.contains("```json\n{\"id\":\"x\"}\n```"), url);
        assertTrue(link.fits());
    }

    @Test
    void aLargeFileIsAttachedInstead() {
        var link = DiscussionLinks.share("Big", null, "{\"x\":\"" + "y".repeat(20_000) + "\"}");

        assertFalse(link.fits());
        assertFalse(link.url().contains("yyyy"));
        assertTrue(URLDecoder.decode(link.url(), StandardCharsets.UTF_8).contains("attach"));
    }
}
