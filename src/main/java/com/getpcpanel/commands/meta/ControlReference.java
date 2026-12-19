package com.getpcpanel.commands.meta;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A command field holding the index of another control of the device (-1: the control the action is on). A shared setup
 * writes it as that control's id, since indices differ between installs.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface ControlReference {
}
