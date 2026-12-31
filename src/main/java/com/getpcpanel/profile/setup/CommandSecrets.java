package com.getpcpanel.profile.setup;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.getpcpanel.report.ProfileRedactor;

import tools.jackson.databind.node.ObjectNode;

/** Leaves out the passwords and keys an action's own fields may hold. */
public final class CommandSecrets {
    private static final Pattern WEB_ADDRESS = Pattern.compile("(?i)https?://\\S+");
    /** A credential in a command line: after -u, a password-like option or variable, or an authorization scheme. */
    private static final Pattern IN_COMMAND = Pattern.compile("(?i)((?:^|\\s)(?:-u|--user)[=\\s]+|(?:^|\\s)sshpass\\s+-p\\s*|[\\w-]*(?:password|passwd|secret|token|api[_-]?key|credential)[\\w-]*\\s*[=:\\s]\\s*|\\b(?:bearer|basic)\\s+(?=[a-z0-9+/=._~-]{12}))(\"[^\"]*\"|'[^']*'|[^\\s\"']+)");

    /** The code of an alarm panel or lock in a Home Assistant action. */
    private static final Pattern YAML_CODE = Pattern.compile("(?im)^(\\s*(?:code|pin)\\s*:[ \\t]*)\\S.*$");

    private CommandSecrets() {
    }

    /** Leaves the secrets out of an HTTP request action's fields. */
    static void cleanRequest(ObjectNode command) {
        command.put("headers", SetupExporter.cleanHeaders(command.path("headers").asString("")));
        command.put("url", SetupExporter.cleanUrl(command.path("url").asString("")));
        command.put("body", SetupExporter.cleanBody(command.path("body").asString("")));
        if (command.path("readUrl").isString()) {
            command.put("readUrl", SetupExporter.cleanUrl(command.path("readUrl").asString("")));
        }
    }

    /**
     * Leaves the secrets out of one action's own fields (not those of actions nested in it), text it types or puts on the
     * clipboard included, since that is often a password. Returns the fields that lost something.
     */
    public static List<String> hide(ObjectNode command) {
        var before = command.deepCopy();
        switch (command.path("_type").asString("")) {
            case "output.http-request" -> cleanRequest(command);
            case "keyboard.keystroke", "clipboard.set" -> {
                if (!command.path("text").asString("").isEmpty()) {
                    command.remove("text");
                }
            }
            case "homeassistant.action", "homeassistant.value" -> {
                if (command.path("action").isString()) {
                    command.put("action", YAML_CODE.matcher(command.path("action").asString("")).replaceAll("$1"));
                }
            }
            default -> {
            }
        }
        var names = new ArrayList<String>();
        command.propertyNames().forEach(names::add);
        for (var name : names) {
            var value = command.get(name);
            if (!value.isString() || "_type".equals(name)) {
                continue;
            }
            if (ProfileRedactor.SECRET_FIELD.matcher(name).matches()) {
                command.remove(name);
            } else {
                command.put(name, cleanText(value.asString("")));
            }
        }
        var hidden = new ArrayList<String>();
        before.properties().forEach(e -> {
            var now = command.path(e.getKey());
            var blank = e.getValue().isNull() || e.getValue().isString() && e.getValue().asString("").isEmpty();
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
