package com.getpcpanel.report;

import java.io.File;
import java.util.ArrayList;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.setup.CommandSecrets;
import com.getpcpanel.util.LocalPaths;
import com.getpcpanel.util.LogSafe;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Renders the user's configuration as JSON with every credential blanked, so a profile attached to a
 * public bug report cannot carry one. Redaction is by field name over the whole serialized tree rather
 * than by a list of known paths: a credential added to a nested integration record, or moved between
 * records, is covered the moment it is named like one. Actions can hold secrets in free text (request
 * headers, a command line, typed text), so every action in the tree also goes through {@link CommandSecrets}, and a command
 * line keeps only its program.
 *
 * <p>An unset value is left alone. {@code "obsPassword": ""} and {@code "obsPassword":
 * "&#42;&#42;&#42;redacted&#42;&#42;&#42;"} mean different things to whoever reads the report — the
 * first says the user never configured one, which is often the bug.
 */
@ApplicationScoped
public class ProfileRedactor {
    public static final String REDACTED = "***redacted***";
    /** Field names treated as credentials wherever they appear in the tree. */
    public static final Pattern SECRET_FIELD = Pattern.compile("(?i).*(password|secret|token|apikey|api_key|credential).*");
    /**
     * Credentials this app protects without naming them like one. Kept in step with
     * {@link com.getpcpanel.util.SecretMasking}, which makes the MQTT username write-only over the
     * settings API — a report that published it would contradict that rule.
     */
    static final Set<String> SECRET_NAMES = Set.of("username");

    @Inject ObjectMapper mapper;

    public String redactedJson(Save save) {
        var tree = mapper.valueToTree(save);
        hideActionSecrets(tree);
        redact(tree);
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(tree);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to render the redacted profile", e);
        }
    }

    /** Every action is an object with a {@code _type}, wherever it sits: a slot, a bank, a focus override, another action. */
    private static void hideActionSecrets(JsonNode node) {
        if (node instanceof ObjectNode object && object.path(Command.TYPE_PROPERTY).isString()) {
            for (var hidden : CommandSecrets.hide(object)) {
                if (!object.has(hidden)) {
                    object.put(hidden, REDACTED);
                }
            }
            hideArguments(object);
        }
        node.forEach(ProfileRedactor::hideActionSecrets);
    }

    /** A password can be any argument of a command line, so only the program is kept. */
    private static void hideArguments(ObjectNode action) {
        var field = switch (action.path(Command.TYPE_PROPERTY).asString("")) {
            case "program.run" -> "command";
            case "program.shortcut" -> "shortcut";
            default -> null;
        };
        if (field != null && action.path(field).isString()) {
            action.put(field, withoutArguments(action.path(field).asString("")));
        }
    }

    /** {@code commandLine} as it is when it is one word or names a file on this PC, else its program and the marker. */
    static String withoutArguments(String commandLine) {
        var text = commandLine.strip();
        var oneWord = text.startsWith("\"") ? text.indexOf('"', 1) == text.length() - 1 : StringUtils.split(text).length <= 1;
        if (oneWord && !text.contains("=") || isLocalFile(text)) {
            return commandLine;
        }
        var program = LogSafe.program(text);
        return oneWord ? program : program + " " + REDACTED;
    }

    private static boolean isLocalFile(String path) {
        return !path.isEmpty() && !LocalPaths.isRemote(path) && new File(path).exists();
    }

    static void redact(JsonNode node) {
        if (node instanceof ObjectNode object) {
            // Snapshot the names: the loop replaces values on the node it is walking.
            var names = new ArrayList<String>();
            object.propertyNames().forEach(names::add);
            for (var name : names) {
                var value = object.get(name);
                if (isSecret(name) && isSet(value)) {
                    object.put(name, REDACTED);
                } else {
                    redact(value);
                }
            }
            return;
        }
        node.forEach(ProfileRedactor::redact);
    }

    static boolean isSecret(String fieldName) {
        return SECRET_FIELD.matcher(fieldName).matches() || SECRET_NAMES.contains(fieldName);
    }

    /** A null or empty value carries nothing to hide, and its absence is itself diagnostic. */
    private static boolean isSet(JsonNode value) {
        return value != null && !value.isNull() && !(value.isString() && value.asString("").isEmpty());
    }
}
