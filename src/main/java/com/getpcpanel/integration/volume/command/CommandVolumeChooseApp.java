package com.getpcpanel.integration.volume.command;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DeviceAction;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.integration.volume.choose.ChooseAppService;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

/**
 * Button action that opens a small window listing the apps with sound, to choose which app a dial controls: a click
 * chooses one, or turning the dial moves the highlight (without changing any volume) and pressing the button again
 * chooses it. The choice is written to the dial's App volume action, as if it had been set on the control page, so it
 * lasts. Pressing the button while the window is open chooses; Esc or Cancel closes it without a change.
 *
 * <p>A {@link DeviceAction}, so it knows the device; the button it belongs to is the running control.
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("volume.choose-app")
@CommandMeta(label = "Choose the app a dial controls", category = CommandCategory.audio, kinds = { CommandKind.button }, icon = "volume")
public class CommandVolumeChooseApp extends Command implements DeviceAction {
    /** Percent of a turn per row when none is set. */
    public static final int DEFAULT_STEP = 10;
    /** The dial or slider whose app is chosen; -1 is the dial this button belongs to. */
    private final int control;
    private final ChooseAppMode mode;
    /** How far (percent of the dial's range) the dial turns to move the highlight one row. */
    private final int step;

    @JsonCreator
    public CommandVolumeChooseApp(@JsonProperty("control") Integer control, @JsonProperty("mode") ChooseAppMode mode, @JsonProperty("step") Integer step) {
        this.control = control == null ? -1 : control;
        this.mode = mode == null ? ChooseAppMode.replace : mode;
        this.step = step == null || step <= 0 ? DEFAULT_STEP : Math.clamp(step, 1, 50);
    }

    @Override
    public void execute(DeviceActionParameters context) {
        var scope = TemplateContext.current();
        var button = scope.button() ? scope.control() : -1;
        var target = control >= 0 ? control : button;
        CdiHelper.getBean(ChooseAppService.class).open(context.device(), button, target, mode, step);
    }

    @Override
    public String buildLabel() {
        return mode == ChooseAppMode.add ? "Add an app to a dial" : "Choose the app of a dial";
    }
}
