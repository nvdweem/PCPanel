package com.getpcpanel.integration.device.command;

import java.time.Duration;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DeviceAction;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.integration.volume.overlay.ControlMapService;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

/** Shows the button's device on the screen with what each of its controls does, while the button is held or for a while. */
@Getter
@ToString(callSuper = true)
@JsonTypeName("device.show-controls")
@CommandMeta(label = "Show what the controls do", category = CommandCategory.system, kinds = {CommandKind.button}, icon = "grid")
public class CommandShowControls extends Command implements DeviceAction {
    private static final int DEFAULT_SECONDS = 10;
    private static final int MOST_SECONDS = 600;
    private static final int USUAL_SIZE = 100;
    private static final int LEAST_SIZE = 40;
    private static final int MOST_SIZE = 200;

    private final boolean whileHeld;
    /** How long it shows; 0 until the next press. */
    private final int seconds;
    /** How large it is, in percent of its usual size. */
    private final int size;

    @JsonCreator
    public CommandShowControls(@JsonProperty("whileHeld") boolean whileHeld, @JsonProperty("seconds") @Nullable Integer seconds,
            @JsonProperty("size") @Nullable Integer size) {
        this.whileHeld = whileHeld;
        this.seconds = seconds == null ? DEFAULT_SECONDS : Math.clamp(seconds, 0, MOST_SECONDS);
        this.size = size == null ? USUAL_SIZE : Math.clamp(size, LEAST_SIZE, MOST_SIZE);
    }

    @Override
    public void execute(DeviceActionParameters context) {
        // a held button that is up already leaves it for a moment, never until a press that would only show it again
        var visible = seconds > 0 ? Duration.ofSeconds(seconds) : whileHeld ? Duration.ofSeconds(DEFAULT_SECONDS) : null;
        CdiHelper.getBean(ControlMapService.class).toggle(context.device(), TemplateContext.current().control(), whileHeld, size / 100f, visible);
    }

    @Override
    public String buildLabel() {
        return "What the controls do";
    }
}
