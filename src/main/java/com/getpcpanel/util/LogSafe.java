package com.getpcpanel.util;

import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;

/**
 * What may be logged of an address or a command line a user configured, since either can hold a password or key and the
 * log goes into bug reports.
 */
public final class LogSafe {
    /** Scheme, then the host and port behind any user info; what follows them (path, query, fragment) is not matched. */
    private static final Pattern ORIGIN = Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*://)(?:[^/?#]*@)?(\\[[^\\]/?#]*\\]|[^:/?#\\s]*)(:\\d+)?");
    private static final Pattern SCHEME = Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]+:).*", Pattern.DOTALL);

    private LogSafe() {
    }

    /** Scheme, host and port of {@code url}; only the scheme for one without a host ({@code mailto:}). */
    public static String origin(@Nullable String url) {
        var text = StringUtils.strip(StringUtils.defaultString(url));
        var origin = ORIGIN.matcher(text);
        if (origin.find()) {
            return origin.group(1) + origin.group(2) + StringUtils.defaultString(origin.group(3));
        }
        var scheme = SCHEME.matcher(text);
        return scheme.matches() ? scheme.group(1) : "(address)";
    }

    /** The name of the program or file a command line or target starts with, without its arguments; an address's {@link #origin}. */
    public static String program(@Nullable String commandLine) {
        var text = StringUtils.strip(StringUtils.defaultString(commandLine));
        if (text.startsWith("\"")) {
            text = StringUtils.substringBefore(text.substring(1), "\"");
        } else {
            var words = StringUtils.split(text);
            text = words.length == 0 ? "" : words[0];
        }
        if (SCHEME.matcher(text).matches()) {
            return origin(text);
        }
        // NAME=value in front of a command sets a variable, and its value can be the secret
        var name = FilenameUtils.getName(text);
        return name.isEmpty() || name.contains("=") ? "(command)" : name;
    }
}
