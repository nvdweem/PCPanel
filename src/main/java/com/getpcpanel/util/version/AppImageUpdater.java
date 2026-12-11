package com.getpcpanel.util.version;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.util.os.ProcessHelper;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Linux AppImage self-update. Runs the bundled {@code appimageupdatetool} on a copy of our own {@code $APPIMAGE}:
 * it reads the zsync update information baked into the AppImage at build time and pulls only the changed blocks from
 * the release it points at. The updated copy replaces {@code $APPIMAGE} only when its SHA-256 is the one that
 * release's signed manifest lists for its AppImage ({@link SignedReleases}), so no unverified file is ever at the path
 * the user launches. Then the updated file is relaunched.
 *
 * <p>The manifest comes from the same release zsync pulls from: the release the update information names
 * ({@link UpdateInfo}), {@code latest} being GitHub's Latest release.
 *
 * <p>Supported only when running as an AppImage — the runtime exports {@code $APPIMAGE} as the absolute
 * path of the outer {@code .AppImage} — and only when {@code appimageupdatetool} is bundled next to our
 * binary (the {@code .deb}/dev runs are not AppImages, so they fall back to the download link).
 * {@code reinstallCurrent()} runs the exact same path so the mechanism can be smoke-tested from the debug
 * page without a newer release existing (zsync finds every block locally and just re-validates + relaunches).
 */
@Log4j2
@ApplicationScoped
public class AppImageUpdater implements PlatformUpdater {
    // appimageupdatetool is itself distributed as an AppImage; bundled next to our binary and run with
    // APPIMAGE_EXTRACT_AND_RUN so it needs no FUSE on the user's machine.
    private static final String TOOL = "appimageupdatetool-x86_64.AppImage";
    static final Pattern APPIMAGE_ASSET = Pattern.compile("^PCPanel-.*-x86_64\\.AppImage$");

    @Inject ProcessHelper processes;
    @Inject SignedReleases signedReleases;

    @Override
    public boolean isSupported() {
        var appImage = System.getenv("APPIMAGE");
        return StringUtils.isNotBlank(appImage) && Files.isRegularFile(Path.of(appImage)) && tool() != null;
    }

    @Override
    public AutoUpdateService.UpdateTarget updateToLatest() throws Exception {
        return runUpdate(true);
    }

    @Override
    public AutoUpdateService.UpdateTarget reinstallCurrent() throws Exception {
        return runUpdate(false);
    }

    private AutoUpdateService.UpdateTarget runUpdate(boolean onlyWhenChanged) throws Exception {
        var appImageEnv = System.getenv("APPIMAGE");
        var tool = tool();
        if (StringUtils.isBlank(appImageEnv) || tool == null) {
            throw new AutoUpdateService.UpdateException("AppImage self-update is only available when running as an AppImage.");
        }
        var appImage = Path.of(appImageEnv);

        var info = UpdateInfo.read(appImage);
        if (info == null || !UpdateSource.GITHUB_REPO.equalsIgnoreCase(info.repository())) {
            throw new AutoUpdateService.UpdateException("This AppImage does not update from " + UpdateSource.GITHUB_REPO + ".");
        }
        var release = info.latest() ? signedReleases.latestRelease() : signedReleases.release(info.tag());
        var manifest = signedReleases.manifest(release);
        var asset = SignedReleases.asset(release, APPIMAGE_ASSET);
        if (asset == null) {
            throw new AutoUpdateService.UpdateException("Release " + manifest.tag() + " has no AppImage.");
        }
        var assetName = asset.path("name").asText();

        // A hidden sibling, so the final move is a rename on one file system.
        var copy = appImage.resolveSibling("." + appImage.getFileName() + ".update");
        try {
            Files.copy(appImage, copy, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
        } catch (IOException e) {
            throw new AutoUpdateService.UpdateException("PCPanel cannot write next to " + appImage + " (" + e.getMessage() + "), so it cannot update itself there.");
        }
        try {
            log.info("Updating a copy of {} via {} from release {}", appImage, tool, manifest.tag());
            // -O overwrites the copy in place (the default writes a new file named after the release);
            // -r removes the .zs-old backup once the new file verifies.
            var result = processes.run(UPDATE_TIMEOUT, Map.of("APPIMAGE_EXTRACT_AND_RUN", "1"), tool, "-O", "-r", copy.toString());
            if (result.timedOut()) {
                throw new AutoUpdateService.UpdateException("The AppImage updater did not finish within " + UPDATE_TIMEOUT.toMinutes() + " minutes.");
            }
            if (result.exitCode() != 0) {
                throw new AutoUpdateService.UpdateException("The AppImage updater exited with code " + result.exitCode() + ".");
            }
            SignedReleases.requireFile(manifest, assetName, copy);
            // Already up to date: relaunching would only have the new instance find the same release and update again,
            // in a loop.
            if (onlyWhenChanged && SignedReleases.sha256(appImage).equals(SignedReleases.sha256(copy))) {
                log.warn("{} is already release {}; not relaunching", appImage, manifest.tag());
                throw new AutoUpdateService.UpdateException("This AppImage is already the latest version, so PCPanel was not restarted.");
            }
            copy.toFile().setExecutable(true, false);
            Files.move(copy, appImage, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(copy);
            Files.deleteIfExists(copy.resolveSibling(copy.getFileName() + ".zs-old"));
        }

        // sh -c 'sleep 3; exec "$0"' <appimage> — $0 is the updated file; exec replaces the shell with it.
        UpdaterRestart.relaunchAndExit(processes, List.of("sh", "-c", "sleep 3; exec \"$0\"", appImage.toString()));
        return new AutoUpdateService.UpdateTarget(manifest.version(), "");
    }

    /** The bundled appimageupdatetool next to our own executable, or null when it is not present. */
    private static String tool() {
        return ProcessHandle.current().info().command()
                            .map(Path::of).map(Path::getParent).filter(Objects::nonNull)
                            .map(dir -> dir.resolve(TOOL))
                            .filter(Files::isExecutable)
                            .map(Path::toString)
                            .orElse(null);
    }

    /**
     * The update information appimagetool baked into the AppImage's {@code .upd_info} ELF section:
     * {@code gh-releases-zsync|owner|repo|tag|zsync file pattern}, where the tag {@code latest} means GitHub's Latest
     * release.
     */
    record UpdateInfo(String repository, String tag) {
        private static final int MAX_SECTIONS = 512;

        boolean latest() {
            return "latest".equals(tag);
        }

        static @Nullable UpdateInfo parse(String text) {
            var parts = text.split("\\|");
            if (parts.length != 5 || !"gh-releases-zsync".equals(parts[0]) || parts[3].isBlank()) {
                return null;
            }
            return new UpdateInfo(parts[1] + "/" + parts[2], parts[3]);
        }

        static @Nullable UpdateInfo read(Path appImage) {
            try {
                var text = section(appImage, ".upd_info");
                return text == null ? null : parse(text);
            } catch (IOException e) {
                log.warn("Could not read the update information of {}: {}", appImage, e.toString());
                return null;
            }
        }

        /** The NUL-terminated text of a section of a little-endian ELF64 file, or null when it has none. */
        static @Nullable String section(Path elf, String name) throws IOException {
            try (var channel = FileChannel.open(elf, StandardOpenOption.READ)) {
                var header = read(channel, 0, 64);
                if (header.getInt(0) != 0x464c457f || header.get(4) != 2 || header.get(5) != 1) {
                    return null; // not ELF64 little-endian
                }
                var sectionTable = header.getLong(0x28);
                var entrySize = Short.toUnsignedInt(header.getShort(0x3a));
                var count = Short.toUnsignedInt(header.getShort(0x3c));
                var namesIndex = Short.toUnsignedInt(header.getShort(0x3e));
                if (entrySize < 0x28 || count > MAX_SECTIONS || namesIndex >= count) {
                    return null;
                }
                var names = read(channel, sectionTable + (long) namesIndex * entrySize, 0x28);
                var namesOffset = names.getLong(0x18);
                var namesSize = (int) Math.min(names.getLong(0x20), 1 << 16);
                var nameTable = read(channel, namesOffset, namesSize);
                for (var i = 0; i < count; i++) {
                    var entry = read(channel, sectionTable + (long) i * entrySize, 0x28);
                    if (name.equals(cString(nameTable, entry.getInt(0)))) {
                        var size = (int) Math.min(entry.getLong(0x20), 1 << 16);
                        return cString(read(channel, entry.getLong(0x18), size), 0);
                    }
                }
                return null;
            }
        }

        private static ByteBuffer read(FileChannel channel, long position, int length) throws IOException {
            if (position < 0 || length < 0 || position + length > channel.size()) {
                throw new IOException("ELF structure outside the file");
            }
            var buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
            while (buffer.hasRemaining()) {
                if (channel.read(buffer, position + buffer.position()) < 0) {
                    throw new IOException("Unexpected end of file");
                }
            }
            return buffer.flip();
        }

        private static @Nullable String cString(ByteBuffer buffer, int offset) {
            if (offset < 0 || offset >= buffer.limit()) {
                return null;
            }
            var end = offset;
            while (end < buffer.limit() && buffer.get(end) != 0) {
                end++;
            }
            return new String(buffer.array(), offset, end - offset, StandardCharsets.UTF_8);
        }
    }
}
