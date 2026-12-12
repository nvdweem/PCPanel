package com.getpcpanel.integration.volume.platform.windows;

import java.util.Locale;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

/**
 * Which of its app's processes a process is, read from its command line. Chromium-based apps (Discord, browsers,
 * most Electron apps) start their helper processes with {@code --type=…}: the one that plays what the web page plays
 * is the audio service ({@code audio}), while sound an app produces itself comes from another (Discord's voice from
 * its {@code renderer}). A process started without a type is {@code main}.
 */
final class ProcessRoles {
    static final String MAIN = "main";
    static final String AUDIO = "audio";
    private static final Pattern TYPE = Pattern.compile("--type=([^\\s\"]+)");
    private static final Pattern UTILITY_SUB_TYPE = Pattern.compile("--utility-sub-type=([^\\s\"]+)");
    private static final String AUDIO_SERVICE = "audio.mojom.AudioService";

    private ProcessRoles() {
    }

    static String of(int pid) {
        return classify(ProcessCommandLine.of(pid));
    }

    static String classify(@Nullable String commandLine) {
        if (commandLine == null) {
            return MAIN;
        }
        var subType = UTILITY_SUB_TYPE.matcher(commandLine);
        if (subType.find() && AUDIO_SERVICE.equals(subType.group(1))) {
            return AUDIO;
        }
        var type = TYPE.matcher(commandLine);
        if (!type.find()) {
            return MAIN;
        }
        var role = type.group(1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]", "-");
        return role.isEmpty() || !Character.isLetter(role.charAt(0)) ? MAIN : role;
    }
}
