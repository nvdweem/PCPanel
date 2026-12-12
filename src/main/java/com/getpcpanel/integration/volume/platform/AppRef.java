package com.getpcpanel.integration.volume.platform;

import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

/**
 * An app as an action names it: its executable (or another name a session answers to), optionally narrowed to the
 * sessions of one {@link AudioSession#role() process role} as {@code name|role}. Some apps play different sounds from
 * different processes of one executable: Discord plays voice from one and its own sounds from another, so
 * {@code Discord.exe|renderer} and {@code Discord.exe|audio} are two targets while {@code Discord.exe} is both.
 */
public record AppRef(String name, @Nullable String role) {
    public static final char SEPARATOR = '|';
    /** What a role looks like, so a name that happens to contain the separator ("News | Browser") is left whole. */
    private static final Pattern ROLE = Pattern.compile("[a-z][a-z0-9-]*");

    public static AppRef parse(@Nullable String ref) {
        var text = StringUtils.defaultString(ref);
        var at = text.lastIndexOf(SEPARATOR);
        if (at > 0) {
            var role = text.substring(at + 1);
            if (ROLE.matcher(role).matches()) {
                return new AppRef(text.substring(0, at), role);
            }
        }
        return new AppRef(text, null);
    }

    /** The app's name without a role. */
    public static String nameOf(@Nullable String ref) {
        return parse(ref).name();
    }

    /** Whether this names sessions of {@code sessionRole}: any role when it has none itself. */
    public boolean accepts(@Nullable String sessionRole) {
        return role == null || role.equals(sessionRole);
    }
}
