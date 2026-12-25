package com.getpcpanel.agent;

import java.util.Map;

import javax.annotation.Nullable;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.rest.model.dto.ControlAssignmentsUpdateDto;

/** What a user does with a control, each with actions of its own. Agents name them as here. */
public enum Slot {
    turn("Turning"), press("Pressing"), doublePress("Double pressing"), hold("Holding"), release("Releasing");

    private final String doing;

    Slot(String doing) {
        this.doing = doing;
    }

    /** For a sentence: "Turning". */
    public String doing() {
        return doing;
    }

    public CommandKind kind() {
        return this == turn ? CommandKind.dial : CommandKind.button;
    }

    private Map<Integer, Commands> data(Profile profile) {
        return switch (this) {
            case turn -> profile.getDialData();
            case press -> profile.getButtonData();
            case doublePress -> profile.getDblButtonData();
            case hold -> profile.getHoldButtonData();
            case release -> profile.getReleaseButtonData();
        };
    }

    /** The control's own actions, which are those of its first bank. */
    @Nullable
    Commands of(Profile profile, int control) {
        return data(profile).get(control);
    }

    @Nullable
    Commands of(Bank bank) {
        return switch (this) {
            case turn -> bank.getDialData();
            case press -> bank.getButtonData();
            case doublePress -> bank.getDblButtonData();
            case hold -> bank.getHoldButtonData();
            case release -> bank.getReleaseButtonData();
        };
    }

    void put(Bank bank, @Nullable Commands commands) {
        switch (this) {
            case turn -> bank.setDialData(commands);
            case press -> bank.setButtonData(commands);
            case doublePress -> bank.setDblButtonData(commands);
            case hold -> bank.setHoldButtonData(commands);
            case release -> bank.setReleaseButtonData(commands);
        }
    }

    /** The update that gives a control these actions of its own. */
    ControlAssignmentsUpdateDto update(Commands commands) {
        return new ControlAssignmentsUpdateDto(this == turn ? commands : null, this == press ? commands : null, this == doublePress ? commands : null,
                this == release ? commands : null, this == hold ? commands : null, null, null);
    }
}
