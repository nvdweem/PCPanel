package com.getpcpanel.util.os;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

/**
 * The full paths of Windows' own programs. Started by a bare name, the search path decides which file of that name runs,
 * and it has folders a user can write.
 */
public final class WindowsTools {
    private WindowsTools() {
    }

    /** Where {@code exe} of Windows is, or just {@code exe} when the Windows folder is unknown ({@code SystemRoot}). */
    public static String path(String exe) {
        return path(System.getenv("SystemRoot"), exe);
    }

    static String path(@Nullable String systemRoot, String exe) {
        if (StringUtils.isBlank(systemRoot)) {
            return exe;
        }
        var folder = switch (exe) {
            case "explorer.exe" -> "";
            case "powershell.exe" -> "\\System32\\WindowsPowerShell\\v1.0";
            default -> "\\System32";
        };
        return StringUtils.removeEnd(systemRoot, "\\") + folder + "\\" + exe;
    }
}
