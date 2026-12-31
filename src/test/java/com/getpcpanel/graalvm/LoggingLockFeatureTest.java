package com.getpcpanel.graalvm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.locks.ReentrantLock;

import org.junit.jupiter.api.Test;

class LoggingLockFeatureTest {
    @Test
    void theLoggingHasThatLock() throws ReflectiveOperationException {
        assertEquals(ReentrantLock.class, Class.forName(LoggingLockFeature.FACTORY).getDeclaredField(LoggingLockFeature.LOCK).getType());
    }

    @Test
    void theNativeBuildUsesIt() throws IOException {
        try (var in = getClass().getResourceAsStream("/META-INF/native-image/com.getpcpanel/pcpanel/native-image.properties")) {
            assertTrue(new String(in.readAllBytes(), StandardCharsets.UTF_8).contains("--features=" + LoggingLockFeature.class.getName()));
        }
    }
}
