package com.getpcpanel.util.version;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import com.getpcpanel.util.version.AutoUpdateService.UpdateException;

/**
 * Where an AppImage gets its updates: the {@code gh-releases-zsync|<owner>|<repo>|<tag>|<file>} text that
 * {@code appimagetool -u} put in its ELF section {@code .upd_info}, which {@code appimageupdatetool} goes by too. Read from
 * the file rather than asked of it with {@code --appimage-updateinformation}, because an AppImage started with
 * {@code APPIMAGE_EXTRACT_AND_RUN} in its environment ignores that argument and starts the app.
 *
 * @param tag a release tag, or {@code latest} for the newest release that is no pre-release
 */
record AppImageUpdateInfo(String repo, String tag) {
    private static final String SECTION = ".upd_info";
    private static final int ELF_HEADER = 64;
    private static final int SECTION_HEADER = 64;
    /** Far more than any part read here takes. */
    private static final int MAX_SECTION = 64 * 1024;

    static AppImageUpdateInfo read(Path appImage) throws IOException {
        try (var file = FileChannel.open(appImage)) {
            return parse(section(file));
        }
    }

    static AppImageUpdateInfo parse(String text) {
        var parts = text.split("\\|", -1);
        if (parts.length != 5 || !"gh-releases-zsync".equals(parts[0]) || !parts[3].matches("[A-Za-z0-9._-]+")) {
            throw new UpdateException("This AppImage does not say where its updates come from, so it was not updated.");
        }
        return new AppImageUpdateInfo(parts[1] + "/" + parts[2], parts[3]);
    }

    /** The text in the section, or an empty one when the file has none. Only 64-bit little-endian files, all we build. */
    private static String section(FileChannel file) throws IOException {
        var header = read(file, 0, ELF_HEADER);
        if (header.getInt(0) != 0x464C457F || header.get(4) != 2 || header.get(5) != 1) {
            return "";
        }
        var count = Short.toUnsignedInt(header.getShort(60));
        var headers = read(file, header.getLong(40), (long) count * SECTION_HEADER);
        var namesAt = Short.toUnsignedInt(header.getShort(62)) * SECTION_HEADER;
        if (namesAt >= headers.limit()) {
            return "";
        }
        var names = text(read(file, headers.getLong(namesAt + 24), headers.getLong(namesAt + 32)));
        for (var at = 0; at < headers.limit(); at += SECTION_HEADER) {
            var name = headers.getInt(at);
            if (name >= 0 && names.startsWith(SECTION + "\0", name)) {
                var text = text(read(file, headers.getLong(at + 24), headers.getLong(at + 32)));
                var end = text.indexOf('\0');
                return (end < 0 ? text : text.substring(0, end)).strip();
            }
        }
        return "";
    }

    private static String text(ByteBuffer bytes) {
        return StandardCharsets.ISO_8859_1.decode(bytes).toString();
    }

    private static ByteBuffer read(FileChannel file, long at, long size) throws IOException {
        if (at < 0 || size < 0 || size > MAX_SECTION || at + size > file.size()) {
            throw new IOException("Not a readable AppImage");
        }
        var bytes = ByteBuffer.allocate((int) size).order(ByteOrder.LITTLE_ENDIAN);
        while (bytes.hasRemaining()) {
            if (file.read(bytes, at + bytes.position()) < 0) {
                throw new IOException("Not a readable AppImage");
            }
        }
        return bytes.flip();
    }
}
