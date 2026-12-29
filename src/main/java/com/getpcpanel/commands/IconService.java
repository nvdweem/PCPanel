package com.getpcpanel.commands;

import static com.getpcpanel.integration.volume.platform.AudioSession.SYSTEM;

import com.getpcpanel.util.image.ArgbImage;
import java.io.File;
import java.net.URI;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.function.BiFunction;

import javax.annotation.Nonnull;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.device.command.CommandBrightness;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDeviceAdvanced;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDeviceToggle;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDeviceToggleAdvanced;
import com.getpcpanel.integration.volume.command.CommandVolumeDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeFocus;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.iconextract.IIconService;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.util.LocalPaths;
import com.getpcpanel.util.image.PngDecoder;

import io.quarkus.arc.All;
import io.quarkus.cache.CacheResult;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

@Log4j2
@ApplicationScoped
public class IconService {
    /** Far above any icon or key picture; longer data URIs are not decoded. */
    static final int MAX_DATA_URI_LENGTH = 2 * 1024 * 1024;

    public ArgbImage DEFAULT;
    public ArgbImage OBS;
    public ArgbImage VOICEMEETER;
    public ArgbImage DEVICE;
    public ArgbImage SYSTEM_SOUND;
    public ArgbImage BRIGHTNESS;

    /** Whether apps have icons here ({@link IIconService}); elsewhere looking for a running app would find none. */
    private static final boolean APP_ICONS = SystemUtils.IS_OS_WINDOWS;

    @Nullable
    private static ArgbImage loadImage(String path) {
        try {
            var url = IconService.class.getResource(path);
            if (url != null) {
                try (var in = url.openStream()) {
                    var img = PngDecoder.decode(in.readAllBytes());
                    if (img != null) {
                        return img;
                    }
                }
            }
        } catch (Throwable t) {
            log.trace("Unable to load image {}", path, t);
        }
        return null;
    }

    private final SafeMap imageHandlers = new SafeMap();
    @Inject
    ISndCtrl sndCtrl;
    @Inject
    IIconService iconService;
    @Inject @All
    List<IIconHandler<?>> iconHandlers;

    @PostConstruct
    public void init() {
        DEFAULT = loadImage("/assets/32x32.png");
        OBS = loadImage("/assets/obs.png");
        VOICEMEETER = loadImage("/assets/voicemeeter.png");
        DEVICE = loadImage("/assets/device.png");
        SYSTEM_SOUND = loadImage("/assets/systemsounds.ico");
        BRIGHTNESS = loadImage("/assets/brightness.png");

        imageHandlers.put(Command.class, (a, b) -> DEFAULT);

        // Dials
        imageHandlers.put(CommandVolumeProcess.class, IconService::getRunningProcessIcon);
        imageHandlers.put(CommandVolumeFocus.class, IconService::getFocusProcessIcon);
        imageHandlers.put(CommandVolumeDevice.class, IconService::getDeviceIcon);
        imageHandlers.put(CommandBrightness.class, (is, cmd) -> BRIGHTNESS == null ? DEFAULT : BRIGHTNESS);

        // Buttons
        imageHandlers.put(CommandVolumeDefaultDeviceAdvanced.class, IconService::getDeviceIcon);
        imageHandlers.put(CommandVolumeDefaultDeviceToggleAdvanced.class, IconService::getDeviceIcon);
        imageHandlers.put(CommandVolumeDefaultDevice.class, IconService::getDeviceIcon);
        imageHandlers.put(CommandVolumeDefaultDeviceToggle.class, IconService::getDeviceIcon);

        // Other handlers
        iconHandlers.forEach(ih -> {
            IIconHandler untyped = ih;
            imageHandlers.put(ih.getCommandClass(), (is, cmd) -> (ArgbImage) untyped.supplyImage(cmd).orElse(null));
        });
    }

    @CacheResult(cacheName = "command-icon")
    @Nonnull
    public ArgbImage getImageFrom(@Nullable Commands commands, @Nullable String overrideIcon) {
        if (!Commands.hasCommands(commands)) {
            return DEFAULT;
        }

        var override = resolveOverrideIcon(overrideIcon);
        if (override != null) {
            return override;
        }

        //noinspection ObjectEquality
        return StreamEx.of(commands.getCommands())
                       .map(imageHandlers::handle)
                       .findFirst(result -> result != null && result != DEFAULT)
                       .orElse(DEFAULT);
    }

    public boolean isDefault(ArgbImage img) {
        //noinspection ObjectEquality
        return img == DEFAULT;
    }

    /**
     * Resolve the per-control overlay icon a user picked for a control (stored in
     * {@link KnobSetting#getOverlayIcon()} for turning it and {@link KnobSetting#getPressOverlayIcon()} for pressing it). The string can be, in priority order:
     * <ul>
     *   <li>a {@code data:image/png;base64,...} URI — a custom image the user uploaded, or a snapshot of an
     *       app icon taken from the picker (issues #121/#122);</li>
     *   <li>an absolute path to an {@code .exe}/{@code .dll} whose icon is extracted;</li>
     *   <li>a bundled classpath resource such as {@code /assets/obs.png};</li>
     *   <li>a running-process name (legacy saves from the app picker, e.g. {@code "Spotify"}) — resolved to
     *       that process's icon. Before issue #121 the picker stored the bare name here and it silently
     *       resolved to nothing, so the overlay showed no icon.</li>
     * </ul>
     * Returns {@code null} when the string is blank or nothing resolves, so the caller falls back to the
     * command-derived icon.
     */
    @Nullable
    private ArgbImage resolveOverrideIcon(@Nullable String iconStr) {
        if (StringUtils.isBlank(iconStr) || LocalPaths.isRemote(iconStr)) {
            return null;
        }
        try {
            if (StringUtils.startsWith(iconStr, "data:")) {
                return decodeImageDataUri(iconStr);
            }
            var file = localIconFile(iconStr);
            if (file != null) {
                var result = iconService.getIconForFile(32, 32, file);
                if (result != null) {
                    return result;
                }
            }
            if (StringUtils.startsWith(iconStr, "/")) {
                var result = loadImage(iconStr);
                if (result != null) {
                    return result;
                }
            }
            // Legacy: the app picker used to store a running-process name (issue #121). Resolve it to that
            // process's icon so previously-configured overlay icons keep working.
            return resolveProcessNameIcon(iconStr);
        } catch (Exception e) {
            log.trace("Unable to load overlay icon {}", iconStr, e);
        }
        return null;
    }

    /**
     * The existing local file an overlay icon names, as an absolute path ({@code C:\icons\mic.png}, what the
     * v1 file picker stored) or a {@code file:} URL. The shell renders it: an image file as its thumbnail, an
     * exe/dll as its icon. Relative values are not files: they are process names or bundled asset paths. Network paths are
     * never looked at ({@link LocalPaths}).
     */
    @Nullable
    static File localIconFile(String iconStr) {
        try {
            if (LocalPaths.isRemote(iconStr)) {
                return null;
            }
            File file;
            if (StringUtils.startsWithIgnoreCase(iconStr, "file:")) {
                var uri = URI.create(iconStr);
                var host = uri.getAuthority();
                if (host != null && !"localhost".equalsIgnoreCase(host)) {
                    return null;
                }
                if (uri.getPath() == null || LocalPaths.isRemote(uri.getPath())) {
                    return null;
                }
                file = Path.of(uri).toFile();
            } else {
                file = new File(iconStr);
            }
            return !LocalPaths.isRemote(file.getPath()) && file.isAbsolute() && file.isFile() ? file : null;
        } catch (IllegalArgumentException | FileSystemNotFoundException e) {
            return null;
        }
    }

    @Nullable
    private ArgbImage resolveProcessNameIcon(String ref) {
        var name = AppRef.nameOf(ref);
        if (StringUtils.equalsIgnoreCase(name, SYSTEM)) {
            return SYSTEM_SOUND;
        }
        if (!APP_ICONS) {
            return null;
        }
        for (var runningProcess : sndCtrl.getRunningApplications()) {
            if (StringUtils.containsIgnoreCase(runningProcess.file().getAbsolutePath(), name)) {
                var image = iconService.getIconForFile(32, 32, runningProcess.file());
                if (image != null) {
                    return image;
                }
            }
        }
        return null;
    }

    /**
     * Decode a {@code data:} URI into an image. Only base64-encoded PNG payloads are supported: the frontend
     * always re-encodes uploaded/snapshotted overlay icons to PNG via a canvas. Returns {@code null} for anything
     * it cannot parse.
     */
    @Nullable
    public static ArgbImage decodeImageDataUri(String uri) {
        if (uri.length() > MAX_DATA_URI_LENGTH) {
            return null;
        }
        var comma = uri.indexOf(',');
        if (comma < 0) {
            return null;
        }
        var meta = uri.substring("data:".length(), comma);
        if (!StringUtils.contains(meta, "base64")) {
            return null;
        }
        try {
            var bytes = Base64.getDecoder().decode(uri.substring(comma + 1).trim());
            return PngDecoder.decode(bytes);
        } catch (RuntimeException e) {
            log.trace("Unable to decode data-uri overlay icon", e);
            return null;
        }
    }

    private ArgbImage getRunningProcessIcon(CommandVolumeProcess commandIcon) {
        var allProcesses = APP_ICONS ? sndCtrl.getRunningApplications() : List.<ISndCtrl.RunningApplication>of();
        for (var ref : commandIcon.getProcessName()) {
            var process = AppRef.nameOf(ref);
            if (StringUtils.equalsIgnoreCase(process, SYSTEM)) {
                return SYSTEM_SOUND;
            }
            for (var runningProcess : allProcesses) {
                if (StringUtils.containsIgnoreCase(runningProcess.file().getAbsolutePath(), process)) {
                    var image = iconService.getIconForFile(32, 32, runningProcess.file());
                    if (image != null) {
                        return image;
                    }
                }
            }
        }
        return DEFAULT;
    }

    private ArgbImage getFocusProcessIcon(CommandVolumeFocus command) {
        if (!APP_ICONS || sndCtrl.getFocusApplication() == null) {
            return DEFAULT;
        }
        var image = iconService.getIconForFile(32, 32, new File(sndCtrl.getFocusApplication()));
        if (image == null) {
            return DEFAULT;
        }
        return image;
    }

    private ArgbImage getDeviceIcon(Command command) {
        return DEVICE;
    }



    private class SafeMap extends HashMap<Class<? extends Command>, BiFunction<IconService, ? extends Command, ArgbImage>> {

        public <T extends Command> void put(Class<T> key, BiFunction<IconService, T, ArgbImage> value) {
            super.put(key, value);
        }

        public <T extends Command> ArgbImage handle(T icon) {
            if (icon == null)
                return DEFAULT;

            //noinspection unchecked
            return ((BiFunction<IconService, T, ArgbImage>) ensureHandler(icon.getClass())).apply(IconService.this, icon);
        }

        @SuppressWarnings("unchecked")
        private <T> BiFunction<IconService, T, ArgbImage> ensureHandler(Class<T> icon) {
            if (imageHandlers.containsKey(icon)) {
                return (BiFunction<IconService, T, ArgbImage>) imageHandlers.get(icon);
            }

            var handler = (BiFunction<IconService, T, ArgbImage>) ensureHandler(icon.getSuperclass());
            imageHandlers.put((Class<? extends Command>) icon, (BiFunction<IconService, ? extends Command, ArgbImage>) handler);
            return handler;
        }
    }
}
