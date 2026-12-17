package com.getpcpanel.integration.volume.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

@EnabledOnOs(OS.WINDOWS)
class ProductNameTest {
    @Test
    void readsTheProductNameOfAnExecutable() {
        var notepad = new File(System.getenv("SystemRoot"), "System32\\notepad.exe");

        assertEquals("Microsoft® Windows® Operating System", ProductName.of(notepad));
    }

    @Test
    void aBareNameOrAMissingFileHasNone() {
        assertNull(ProductName.of(new File("ms-teams.exe")));
        assertNull(ProductName.of(new File("C:\\nowhere\\missing.exe")));
        assertNull(ProductName.of(null));
    }
}
