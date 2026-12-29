package com.getpcpanel.integration.volume.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;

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

    @Test
    void aLengthPastTheVersionBlockEndsWithTheBlock() {
        try (var data = new Memory(16)) {
            data.write(0, "\0\0Produc".toCharArray(), 0, 8);

            assertEquals("Produc", ProductName.text(data, data.share(4), 0xFFFF));
            assertEquals("Pro", ProductName.text(data, data.share(4), 3));
            assertEquals("", ProductName.text(data, new Pointer(Pointer.nativeValue(data) + 32), 4));
        }
    }

    @Test
    void theTextEndsAtItsTerminator() {
        try (var data = new Memory(16)) {
            data.write(0, "Teams\0xx".toCharArray(), 0, 8);

            assertEquals("Teams", ProductName.text(data, data.share(0), 8));
        }
    }
}
