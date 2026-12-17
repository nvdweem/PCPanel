package com.getpcpanel.integration.volume.platform.windows;

import java.io.File;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.sun.jna.Memory;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import lombok.extern.log4j.Log4j2;

/** The product name in an executable's version resource ("Microsoft Teams" for {@code ms-teams.exe}). */
@Log4j2
final class ProductName {
    /** US English, Unicode: what most executables carry, and what {@code SndCtrl.dll} reads. */
    private static final String FALLBACK_TRANSLATION = "040904B0";

    private ProductName() {
    }

    /** Null when the file has no version resource, no product name, or may not be read. */
    @Nullable
    static String of(@Nullable File executable) {
        if (executable == null || !executable.isAbsolute()) {
            return null;
        }
        try {
            return read(executable.getPath());
        } catch (Throwable e) {
            log.debug("Unable to read the product name of {}", executable, e);
            return null;
        }
    }

    @Nullable
    private static String read(String path) {
        var version = WinVersion.INSTANCE;
        var size = version.GetFileVersionInfoSize(path, new IntByReference());
        if (size <= 0) {
            return null;
        }
        var data = new Memory(size);
        if (!version.GetFileVersionInfo(path, 0, size, data)) {
            return null;
        }
        var translation = translation(data);
        var name = query(data, translation);
        if (name == null && !FALLBACK_TRANSLATION.equals(translation)) {
            name = query(data, FALLBACK_TRANSLATION);
        }
        return StringUtils.trimToNull(name);
    }

    /** The first language and code page the resource lists, as the hex key of its string table. */
    private static String translation(Memory data) {
        var buffer = new PointerByReference();
        var length = new IntByReference();
        if (WinVersion.INSTANCE.VerQueryValue(data, "\\VarFileInfo\\Translation", buffer, length) && length.getValue() >= 4) {
            var language = buffer.getValue().getShort(0) & 0xFFFF;
            var codePage = buffer.getValue().getShort(2) & 0xFFFF;
            return "%04X%04X".formatted(language, codePage);
        }
        return FALLBACK_TRANSLATION;
    }

    @Nullable
    private static String query(Memory data, String translation) {
        var buffer = new PointerByReference();
        var length = new IntByReference();
        if (!WinVersion.INSTANCE.VerQueryValue(data, "\\StringFileInfo\\" + translation + "\\ProductName", buffer, length)
                || length.getValue() <= 0) {
            return null;
        }
        // The length counts characters, a terminator included when there is one; it bounds the read either way.
        var chars = buffer.getValue().getCharArray(0, length.getValue());
        var end = 0;
        while (end < chars.length && chars[end] != 0) {
            end++;
        }
        return new String(chars, 0, end);
    }
}
