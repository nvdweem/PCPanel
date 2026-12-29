package com.getpcpanel.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class LogSafeTest {
    @Test
    void anAddressKeepsOnlySchemeHostAndPort() {
        assertEquals("https://host.example:8443", LogSafe.origin("https://user:pw@host.example:8443/hook/SECRET?token=SECRET#SECRET"));
        assertEquals("http://host.example", LogSafe.origin(" http://host.example?key=SECRET"));
        assertEquals("http://[::1]:80", LogSafe.origin("http://[::1]:80/SECRET"));
        assertEquals("http://user", LogSafe.origin("http://user:pa/SECRET@host"));
        assertEquals("mailto:", LogSafe.origin("mailto:someone@example.com"));
        assertEquals("(address)", LogSafe.origin("host.example/SECRET"));
    }

    @Test
    void aCommandLineKeepsOnlyItsProgram() {
        assertEquals("tool.exe", LogSafe.program("\"C:/Program Files/x/tool.exe\" --token SECRET"));
        assertEquals("curl", LogSafe.program("/usr/bin/curl -u me:SECRET https://host"));
        assertEquals("https://host.example", LogSafe.program("https://host.example/SECRET"));
        assertEquals("(command)", LogSafe.program("TOKEN=SECRET run"));
        assertEquals("(command)", LogSafe.program(""));
    }
}
