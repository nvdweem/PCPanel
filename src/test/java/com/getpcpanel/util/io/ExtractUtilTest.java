package com.getpcpanel.util.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.file.Files;

import org.junit.jupiter.api.Test;

class ExtractUtilTest {
    private static final String RESOURCE = "SndCtrl.dll";

    @Test
    void everyExtractionIsWrittenAfreshIntoItsOwnFolder() throws Exception {
        var sut = new ExtractUtil();
        var first = sut.extractAndDeleteOnExit(RESOURCE);
        Files.writeString(first.toPath(), "someone else's");

        var second = sut.extractAndDeleteOnExit(RESOURCE);

        assertNotEquals(first.getParentFile(), second.getParentFile());
        try (var bundled = ExtractUtilTest.class.getResourceAsStream("/" + RESOURCE)) {
            assertArrayEquals(bundled.readAllBytes(), Files.readAllBytes(second.toPath()));
        }
    }
}
