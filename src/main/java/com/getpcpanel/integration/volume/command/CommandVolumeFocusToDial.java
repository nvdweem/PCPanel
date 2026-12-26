package com.getpcpanel.integration.volume.command;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DeviceAction;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.commands.meta.ControlReference;
import com.getpcpanel.integration.volume.choose.ChooseAppService;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

/**
 * Button action that puts the app in front on a dial, or takes it off, right away: the same change to the dial's
 * actions as {@link CommandVolumeChooseApp}, without a window to choose in.
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("volume.focus-to-dial")
@CommandMeta(label = "Put the focused app on a dial", category = CommandCategory.audio, kinds = { CommandKind.button }, icon = "focus")
public class CommandVolumeFocusToDial extends Command implements DeviceAction {
    /** The dial or slider whose apps change; -1 is the dial this button belongs to. */
    @ControlReference
    private final int control;
    private final FocusAppMode mode;

    @JsonCreator
    public CommandVolumeFocusToDial(@JsonProperty("control") Integer control, @JsonProperty("mode") FocusAppMode mode) {
        this.control = control == null ? -1 : control;
        this.mode = mode == null ? FocusAppMode.replace : mode;
    }

    @Override
    public void execute(DeviceActionParameters context) {
        var scope = TemplateContext.current();
        var button = scope.button() ? scope.control() : -1;
        CdiHelper.getBean(ChooseAppService.class).putFocusedApp(context.device(), button, control >= 0 ? control : button, mode);
    }

    @Override
    public String buildLabel() {
        return "Focused app to a dial";
    }
}
