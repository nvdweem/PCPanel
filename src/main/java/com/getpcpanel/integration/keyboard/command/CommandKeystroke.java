package com.getpcpanel.integration.keyboard.command;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.ButtonAction;
import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.integration.keyboard.Keyboard;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;
import lombok.extern.log4j.Log4j2;

/**
 * Button action that synthesises keyboard input. Two flavors, selected by {@link #type}:
 * <ul>
 *     <li>{@link KeystrokeType#KEY} — presses a single key combination such as {@code ctrl+shift+A}
 *     (the cross-platform "{@code modifier+modifier+key}" format the {@link Keyboard} backend parses).</li>
 *     <li>{@link KeystrokeType#TEXT} — types an arbitrary string character-by-character.</li>
 * </ul>
 * Profiles saved before this field existed deserialize with a {@code null} {@code type}, which
 * defaults to {@link KeystrokeType#KEY} so legacy {@code keystroke} values keep working.
 */
@Getter
@Log4j2
@ToString(callSuper = true)
@JsonTypeName("keyboard.keystroke")
@CommandMeta(label = "Keystroke", category = CommandCategory.system, kinds = {CommandKind.button}, icon = "keyboard", legacyIds = {"com.getpcpanel.commands.command.CommandKeystroke"})
public class CommandKeystroke extends Command implements ButtonAction {
    public enum KeystrokeType {
        /** Single key combination (modifiers + one key). */
        KEY,
        /** Arbitrary text typed out character-by-character. */
        TEXT
    }

    private final KeystrokeType type;
    private final String keystroke;
    private final String text;

    @JsonCreator
    public CommandKeystroke(@JsonProperty("type") KeystrokeType type,
            @JsonProperty("keystroke") String keystroke,
            @JsonProperty("text") String text) {
        this.type = type == null ? KeystrokeType.KEY : type;
        this.keystroke = keystroke;
        this.text = text;
    }

    @Override
    public void execute() {
        var keyboard = CdiHelper.getBean(Keyboard.class);
        if (type == KeystrokeType.TEXT) {
            keyboard.typeText(text);
        } else {
            keyboard.executeKeyStroke(keystroke);
        }
    }

    @Override
    public String buildLabel() {
        // never the text it types: a label shows on screen, on a display and to agents, and the text is often a password
        return type == KeystrokeType.TEXT ? StringUtils.isEmpty(text) ? "" : "Type text" : StringUtils.defaultString(keystroke);
    }
}
