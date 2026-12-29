package com.getpcpanel.util;

import java.util.regex.Pattern;

/**
 * Tells paths on this computer from paths that reach elsewhere. Looking at a network path is already a connection: Windows
 * signs in to the server of a {@code \\\\host\\share} path with the user's credentials, so a path from a setup, a request or a
 * settings file is checked here, as text, before any file-system call on it.
 */
public final class LocalPaths {
    private static final Pattern DRIVE_PATH = Pattern.compile("[A-Za-z]:[\\\\/].*");

    private LocalPaths() {
    }

    /** A network (UNC) or Windows device-namespace path: two leading slashes of either kind, or {@code \??\}. */
    public static boolean isRemote(String path) {
        var normalized = path.strip().replace('/', '\\');
        return normalized.startsWith("\\\\") || normalized.startsWith("\\??\\");
    }

    /** An absolute Windows path on a drive letter, such as {@code C:\Program Files}. */
    public static boolean isLocalWindowsPath(String path) {
        return DRIVE_PATH.matcher(path).matches();
    }
}
