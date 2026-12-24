package com.getpcpanel.profile.dto;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.getpcpanel.commands.Commands;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A further set of actions for a control: its dial actions and its single, double, hold and release presses; a slot
 * without actions is null. A bank is named; banks with the same name on the controls of a profile are the same bank.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class Bank {
    private String id;
    @Nullable private String name;
    @Nullable private Commands dialData;
    @Nullable private Commands buttonData;
    @Nullable private Commands dblButtonData;
    @Nullable private Commands holdButtonData;
    @Nullable private Commands releaseButtonData;

    public Bank(String id, @Nullable String name, @Nullable Commands dialData, @Nullable Commands buttonData) {
        this(id, name, dialData, buttonData, null, null, null);
    }
}
