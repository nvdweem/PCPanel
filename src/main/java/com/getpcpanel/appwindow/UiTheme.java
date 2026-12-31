package com.getpcpanel.appwindow;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** The colors the UI is shown in. */
public enum UiTheme {
    /** Light or dark, as the system is, also when that changes. */
    @JsonEnumDefaultValue
    SYSTEM,
    LIGHT,
    DARK
}
