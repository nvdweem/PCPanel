package com.getpcpanel.profile.dto;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A control's banks. The first bank is the control's own actions (named {@code firstName}), so a version without banks
 * runs it; {@code banks} are the further ones, in order.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ControlBanks {
    @Nullable private String firstName;
    private List<Bank> banks = new ArrayList<>();
}
