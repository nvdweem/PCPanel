package com.getpcpanel.integration.display.command;

import java.util.List;
import java.util.Objects;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.LevelReadable;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.integration.display.DisplayBrightness;
import com.getpcpanel.integration.display.DisplayPower;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

/** Dial action for the brightness of the monitors, unlike the panel's own lights ({@code device.brightness}). */
@Getter
@ToString(callSuper = true)
@JsonTypeName("display.brightness")
@CommandMeta(label = "Monitor brightness", category = CommandCategory.system, kinds = {CommandKind.dial}, icon = "sun")
public class CommandDisplayBrightness extends Command implements DialAction, LevelReadable {
    /** {@link DisplayPower.DisplayInfo#id Ids} of the chosen monitors; empty means all of them. */
    private final List<String> displays;
    private final DialCommandParams dialParams;

    @JsonCreator
    public CommandDisplayBrightness(@JsonProperty("displays") @Nullable List<String> displays, @JsonProperty("dialParams") DialCommandParams dialParams) {
        this.displays = displays == null ? List.of() : displays.stream().filter(Objects::nonNull).toList();
        this.dialParams = dialParams;
    }

    @Override
    public void execute(DialActionParameters context) {
        CdiHelper.getBean(DisplayBrightness.class).set(displays, context.dial().getValue(this, 0, 1));
    }

    @Override
    @Nullable
    public Float readLevel() {
        return CdiHelper.getBean(DisplayBrightness.class).level(displays);
    }

    @Override
    public String buildLabel() {
        return "";
    }
}
