package com.getpcpanel.util.version;

import java.time.Duration;

/**
 * One platform's self-update transport, selected at runtime by {@link AutoUpdateService} from the way the
 * app is packaged: the Windows Inno Setup installer, a Linux AppImage (zsync), a Linux Flatpak
 * (OSTree), or a macOS app ({@code .dmg}). At most one is {@link #isSupported()} in a given process; the others report false and are
 * never chosen. Implementations are {@code @ApplicationScoped} beans discovered via
 * {@code Instance<PlatformUpdater>}.
 */
public interface PlatformUpdater {
    /** How long an update tool may run - it downloads the new release, so slow connections are expected. */
    Duration UPDATE_TIMEOUT = Duration.ofMinutes(15);

    /** True when this transport can perform an in-place update for the running install. */
    boolean isSupported();

    /** Update to the newest available release of the running channel, then restart. */
    AutoUpdateService.UpdateTarget updateToLatest() throws Exception;

    /**
     * Debug/testing: re-run the update path against the current version, so the mechanism can be exercised
     * without waiting for a newer release.
     */
    AutoUpdateService.UpdateTarget reinstallCurrent() throws Exception;
}
