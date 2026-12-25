package com.getpcpanel.profile.setup;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.getpcpanel.report.ProfileRedactor;

/** Leaves out the passwords and keys an action's own fields may hold. */
public final class CommandSecrets {
    private static final Pattern WEB_ADDRESS = Pattern.compile("(?i)https?://\\S+");
    /** A credential in a command line: after -u, a password-like option or variable, or an authorization scheme. */
    private static final Pattern IN_COMMAND = Pattern.compile("(?i)((?:^|\\s)(?:-u|--user)[=\\s]+|[\\w-]*(?:password|passwd|secret|token|api[_-]?key|credential)[\\w-]*\\s*[=:\\s]\\s*|\\b(?:bearer|basic)\\s+(?=[a-z0-9+/=._~-]{12}))(\"[^\"]*\"|'[^']*'|[^\\s\"']+)");

    private CommandSecrets() {
    }

    /** Leaves the secrets out of an HTTP request action's fields. */
    static void cleanRequest(ObjectNode command) {
        command.put("headers", SetupExporter.cleanHeaders(command.path("headers").asText("")));
        command.put("url", SetupExporter.cleanUrl(command.path("url").asText("")));
        command.put("body", SetupExporter.cleanBody(command.path("body").asText("")));
        if (command.path("readUrl").isTextual()) {
            command.put("readUrl", SetupExporter.cleanUrl(command.path("readUrl").asText()));
        }
    }

    /**
     * Leaves the secrets out of one action's own fields (not those of actions nested in it), text it types or puts on the
     * clipboard included, since that is often a password. Returns the fields that lost something.
     */
    public static List<String> hide(ObjectNode command) {
        var before = command.deepCopy();
        switch (command.path("_type").asText("")) {
            case "output.http-request" -> cleanRequest(command);
            case "keyboard.keystroke", "clipboard.set" -> {
                if (!command.path("text").asText("").isEmpty()) {
                    command.remove("text");
                }
            }
            default -> {
            }
        }
        var names = new ArrayList<String>();
        command.fieldNames().forEachRemaining(names::add);
        for (var name : names) {
            var value = command.get(name);
            if (!value.isTextual() || "_type".equals(name)) {
                continue;
            }
            if (ProfileRedactor.SECRET_FIELD.matcher(name).matches()) {
                command.remove(name);
            } else {
                command.put(name, cleanText(value.asText()));
            }
        }
        var hidden = new ArrayList<String>();
        before.fields().forEachRemaining(e -> {
            var now = command.path(e.getKey());
            var blank = e.getValue().isNull() || e.getValue().isTextual() && e.getValue().asText().isEmpty();
            if (!blank && !e.getValue().equals(now)) {
                hidden.add(e.getKey());
            }
        });
        return hidden;
    }

    private static String cleanText(String text) {
        var clean = WEB_ADDRESS.matcher(text).replaceAll(m -> quote(SetupExporter.cleanUrl(m.group())));
        clean = clean.contains("{") ? SetupExporter.cleanBody(clean) : clean;
        return IN_COMMAND.matcher(clean).replaceAll(m -> quote(m.group(1)));
    }

    private static String quote(String text) {
        return java.util.regex.Matcher.quoteReplacement(text);
    }
}
