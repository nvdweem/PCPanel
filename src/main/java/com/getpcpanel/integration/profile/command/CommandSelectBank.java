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
import com.getpcpanel.profile.BankSwitcher;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

/**
 * Switches the profile's active bank: the next or previous one, the first one, or a bank by name. Every control that has
 * that bank follows. Lit while its bank is the active one.
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("profile.select-bank")
@CommandMeta(label = "Select bank", category = CommandCategory.system, kinds = {CommandKind.button}, icon = "chevrons-right")
public class CommandSelectBank extends Command implements DeviceAction, StateReadable {
    @Nullable private final String bank;

    @JsonCreator
    public CommandSelectBank(@JsonProperty("bank") @Nullable String bank) {
        this.bank = bank;
    }

    @Override
    public void execute(DeviceActionParameters context) {
        var name = CdiHelper.getBean(BankSwitcher.class).select(context.device(), bank);
        if (name != null) {
            ButtonFeedbackEvent.forCurrentControl(name, null).ifPresent(CdiHelper::fire);
        }
    }

    @Nullable
    @Override
    public Boolean readState(String serial, int control) {
        return CdiHelper.getBean(BankSwitcher.class).isActive(serial, bank);
    }

    @Override
    public String buildLabel() {
        return switch (StringUtils.defaultIfBlank(bank, BankSwitcher.FIRST)) {
            case BankSwitcher.NEXT -> "Next bank";
            case BankSwitcher.PREVIOUS -> "Previous bank";
            case BankSwitcher.FIRST -> "First bank";
            default -> "Select bank " + bank;
        };
    }
}
