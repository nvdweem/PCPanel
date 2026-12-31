package com.getpcpanel.device.provider.deej;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;

class JSerialCommArchFixTest {
    @Test
    void theBundledLibraryOfEachUnixBuildIsFound() {
        for (var resource : new String[] { "/Linux/" + JSerialCommArchFix.unixArchSubdir("amd64", false) + "/libjSerialComm.so",
                "/Linux/" + JSerialCommArchFix.unixArchSubdir("aarch64", false) + "/libjSerialComm.so",
                "/OSX/" + JSerialCommArchFix.unixArchSubdir("x86_64", true) + "/libjSerialComm.jnilib",
                "/OSX/" + JSerialCommArchFix.unixArchSubdir("aarch64", true) + "/libjSerialComm.jnilib" }) {
            assertNotNull(JSerialCommArchFix.class.getResource(resource), resource);
        }
        assertEquals("armv8_64", JSerialCommArchFix.unixArchSubdir("aarch64", false));
    }
}
