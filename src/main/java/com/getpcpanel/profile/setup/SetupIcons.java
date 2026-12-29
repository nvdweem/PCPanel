package com.getpcpanel.profile.setup;

import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.getpcpanel.profile.dto.KnobSetting;

/**
 * The overlay icons a shared setup may carry: an inline PNG, a picture that comes with the app, or an app's name, as the
 * icon picker stores for an app without an icon. Anything else, such as a path or an address, names something of the
 * computer it came from or elsewhere and is left out.
 */
final class SetupIcons {
    /** Well above the 64 px pictures the app stores. */
    static final int MAX_DATA_URI_LENGTH = 100_000;
    private static final Pattern PNG = Pattern.compile("data:image/png;base64,[A-Za-z0-9+/]+={0,2}");
    private static final Pattern APP_NAME = Pattern.compile("[^\\\\/:\\p{Cntrl}]{1,128}");
    private static final Set<String> BUNDLED = Set.of("/assets/32x32.png", "/assets/brightness.png", "/assets/device.png",
            "/assets/obs.png", "/assets/systemsounds.ico", "/assets/voicemeeter.png");

    private SetupIcons() {
    }

    static KnobSetting sanitize(KnobSetting setting) {
        keep(setting::getOverlayIcon, setting::setOverlayIcon);
        keep(setting::getTurnOverlayIcon, setting::setTurnOverlayIcon);
        keep(setting::getPressOverlayIcon, setting::setPressOverlayIcon);
        keep(setting::getDblPressOverlayIcon, setting::setDblPressOverlayIcon);
        keep(setting::getHoldOverlayIcon, setting::setHoldOverlayIcon);
        keep(setting::getReleaseOverlayIcon, setting::setReleaseOverlayIcon);
        return setting;
    }

    private static void keep(Supplier<String> get, Consumer<String> set) {
        var icon = get.get();
        if (icon != null && !icon.isEmpty() && !allowed(icon)) {
            set.accept(null);
        }
    }

    static boolean allowed(@Nullable String icon) {
        if (icon == null) {
            return false;
        }
        if (icon.startsWith("data:")) {
            return icon.length() <= MAX_DATA_URI_LENGTH && PNG.matcher(icon).matches();
        }
        return BUNDLED.contains(icon) || APP_NAME.matcher(icon).matches();
    }
}
