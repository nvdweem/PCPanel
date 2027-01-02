package com.getpcpanel.integration.volume.platform.osx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import com.getpcpanel.util.os.ProcessHelper;

/** An app that plays a tone at half of full scale, built from {@code mac-player.m} with the compiler of the Mac. */
public final class MacPlayer implements AutoCloseable {
    public static final String NAME = "PCPanelTestPlayer";
    public static final float PEAK = 0.5f;
    private static final int RATE = 48_000;
    private static final Duration PATIENCE = Duration.ofSeconds(60);

    private final ProcessHelper processes = new ProcessHelper();
    private final Path app;
    private final Path tone;

    public MacPlayer(Path folder) throws Exception {
        app = folder.resolve(NAME + ".app").toAbsolutePath();
        var contents = Files.createDirectories(app.resolve("Contents"));
        var executable = Files.createDirectories(contents.resolve("MacOS")).resolve(NAME);
        var source = folder.resolve("mac-player.m").toAbsolutePath();
        try (var in = MacPlayer.class.getResourceAsStream("/mac-player.m")) {
            Files.write(source, in.readAllBytes());
        }
        Files.writeString(contents.resolve("Info.plist"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <plist version="1.0"><dict>
                <key>CFBundleIdentifier</key><string>com.getpcpanel.testplayer</string>
                <key>CFBundleName</key><string>%1$s</string>
                <key>CFBundleExecutable</key><string>%1$s</string>
                <key>CFBundlePackageType</key><string>APPL</string>
                </dict></plist>
                """.formatted(NAME));
        run("clang", "-fobjc-arc", "-framework", "Cocoa", source.toString(), "-o", executable.toString());
        run("codesign", "--force", "--sign", "-", app.toString());
        tone = folder.resolve("tone.wav").toAbsolutePath();
        Files.write(tone, tone());
    }

    /** Ten seconds of 440 Hz, a whole number of periods so it loops without a click. */
    private static byte[] tone() throws IOException {
        var data = ByteBuffer.allocate(RATE * 10 * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (var i = 0; i < RATE * 10; i++) {
            var sample = (short) Math.round(Math.sin(2 * Math.PI * 440 * i / RATE) * PEAK * Short.MAX_VALUE);
            data.putShort(sample).putShort(sample);
        }
        var header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + data.capacity()).put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
              .putInt(16).putShort((short) 1).putShort((short) 2).putInt(RATE).putInt(RATE * 4).putShort((short) 4).putShort((short) 16)
              .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(data.capacity());
        var out = new ByteArrayOutputStream();
        out.write(header.array());
        out.write(data.array());
        return out.toByteArray();
    }

    public void play() throws Exception {
        run("open", "-n", app.toString(), "--args", tone.toString());
    }

    public void quit() throws Exception {
        processes.run(PATIENCE, "pkill", "-x", NAME);
    }

    private void run(String... command) throws Exception {
        var result = processes.run(PATIENCE, command);
        assertTrue(result.succeeded(), String.join(" ", command) + ": " + result);
    }

    @Override
    public void close() throws Exception {
        quit();
    }
}
