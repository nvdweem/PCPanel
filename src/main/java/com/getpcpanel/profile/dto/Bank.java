package com.getpcpanel.profile.dto;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.getpcpanel.commands.Commands;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A further set of actions for a control: its dial actions, and optionally press actions in place of the control's own
 * (null keeps the control's).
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
}
