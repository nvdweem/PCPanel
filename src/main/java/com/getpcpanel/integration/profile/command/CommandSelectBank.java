package com.getpcpanel.integration.profile.command;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.ButtonFeedbackEvent;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DeviceAction;
import com.getpcpanel.commands.command.StateReadable;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.commands.meta.ControlReference;
import com.getpcpanel.profile.BankSwitcher;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

/**
 * Switches which bank of actions a control runs: the next or previous one, the control's own actions, or a bank by id.
 * {@code control} -1 is the control the action is on. Lit while its bank is the one running.
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("profile.select-bank")
@CommandMeta(label = "Select bank", category = CommandCategory.system, kinds = {CommandKind.button}, icon = "chevrons-right")
public class CommandSelectBank extends Command implements DeviceAction, StateReadable {
    @ControlReference
    private final int control;
    @Nullable private final String bank;

    @JsonCreator
    public CommandSelectBank(@JsonProperty("control") @Nullable Integer control, @JsonProperty("bank") @Nullable String bank) {
        this.control = control == null ? -1 : control;
        this.bank = bank;
    }

    private int target(String serial, int own) {
        return control >= 0 ? control : CdiHelper.getBean(BankSwitcher.class).ownControl(serial, own);
    }

    @Override
    public void execute(DeviceActionParameters context) {
        var own = TemplateContext.current().control();
        var name = CdiHelper.getBean(BankSwitcher.class).select(context.device(), target(context.device(), own), bank);
        if (name != null) {
            ButtonFeedbackEvent.forCurrentControl(name, null).ifPresent(CdiHelper::fire);
        }
    }

    @Nullable
    @Override
    public Boolean readState(String serial, int control) {
        return CdiHelper.getBean(BankSwitcher.class).isActive(serial, target(serial, control), bank);
    }

    @Override
    public String buildLabel() {
        return switch (StringUtils.defaultIfBlank(bank, BankSwitcher.FIRST)) {
            case BankSwitcher.NEXT -> "Next bank";
            case BankSwitcher.PREVIOUS -> "Previous bank";
            case BankSwitcher.FIRST -> "First bank";
            default -> "Select bank";
        };
    }
}
