package com.getpcpanel.integration.volume.platform;

import java.util.Collection;
import java.util.List;
import java.util.Map;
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
    private static final Map<String, String> DISCORD_ROLES = Map.of("renderer", "voice", "audio", "app sounds");
    /** Microsoft Teams plays from its WebView2 audio service and from its own process, which only has a session during a call. */
    private static final List<String> TEAMS_ROLES = List.of("audio", "main");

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

    /**
     * The reference as shown to the user: {@code Discord.exe · voice} for {@code Discord.exe|renderer}, a reference
     * without a role as it is. Discord's roles go by what they play; other apps show the role itself. The settings
     * UI names them the same way ({@code features/commands/app-ref.ts}).
     */
    public static String label(@Nullable String ref) {
        var parsed = parse(ref);
        if (parsed.role() == null) {
            return parsed.name();
        }
        return parsed.name() + " · " + roleLabel(parsed.name(), parsed.role());
    }

    /** The name role {@code role} goes by for app {@code app}: what Discord's roles play, the role itself otherwise. */
    public static String roleLabel(String app, String role) {
        var known = StringUtils.startsWithIgnoreCase(app, "discord") ? DISCORD_ROLES.get(role) : null;
        return StringUtils.defaultString(known, role);
    }

    /**
     * The roles {@code app} is known to play sound from, so they are offered before it has been heard from each. The
     * settings UI offers the same ({@code knownRoles} in {@code features/commands/app-ref.ts}).
     */
    public static List<String> knownRoles(String app) {
        if (StringUtils.startsWithIgnoreCase(app, "discord")) {
            return List.of("renderer", "audio");
        }
        return app.matches("(?i)ms-teams(\\.exe)?") ? TEAMS_ROLES : List.of();
    }

    public static List<String> labels(@Nullable Collection<String> refs) {
        return refs == null ? List.of() : refs.stream().map(AppRef::label).toList();
    }

    /** {@link #label} without the {@code .exe}, for where a name should be short: {@code Discord · voice}. */
    public static String shortLabel(@Nullable String ref) {
        var parsed = parse(ref);
        var app = StringUtils.removeEndIgnoreCase(parsed.name(), ".exe");
        return parsed.role() == null ? app : app + " · " + roleLabel(parsed.name(), parsed.role());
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
