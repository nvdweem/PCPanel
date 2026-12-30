package com.getpcpanel.platform.process;

import java.util.regex.Pattern;

import javax.annotation.Nullable;

/**
 * Websites installed as apps in a Chromium-based browser. All of them run in the browser's own process, so on Linux one is
 * known by the class of its window: {@code msedge-<app id>-Default}, {@code crx_<app id>}, or
 * {@code chrome-<address>__<path>-Default} for one started by its address.
 */
public final class WebApps {
    private static final Pattern WINDOW_CLASS = Pattern.compile("(?i)[\\w.-]+-[a-p]{32}-.+|crx_[a-p]{32}|[\\w.-]+__\\S*-(?:default|profile_\\d+)");

    private WebApps() {
    }

    public static boolean isWebApp(@Nullable String name) {
        return name != null && WINDOW_CLASS.matcher(name).matches();
    }
}
