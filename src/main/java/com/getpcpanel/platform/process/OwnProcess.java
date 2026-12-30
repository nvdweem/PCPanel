package com.getpcpanel.platform.process;

import java.io.File;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.sun.jna.Platform;

import lombok.experimental.UtilityClass;

/** Recognizes PCPanel itself: this process, and the app and picker windows, which it starts from its own executable. */
@UtilityClass
public class OwnProcess {
    public static boolean isPid(long pid) {
        var self = ProcessHandle.current();
        return pid == self.pid() || ProcessHandle.of(pid).filter(p -> isDescendant(p, self) && isExecutable(p.info().command().orElse(null))).isPresent();
    }

    /** Whether {@code path} is the executable PCPanel runs from. */
    public static boolean isExecutable(@Nullable String path) {
        var own = ProcessHandle.current().info().command().orElse(null);
        if (StringUtils.isBlank(path) || own == null) {
            return false;
        }
        return Platform.isWindows() ? new File(own).getPath().equalsIgnoreCase(new File(path).getPath()) : own.equals(path);
    }

    /** A program that PCPanel started for the user is a descendant too, so this alone does not make one of our windows. */
    private static boolean isDescendant(ProcessHandle process, ProcessHandle of) {
        for (var parent = process.parent(); parent.isPresent(); parent = parent.get().parent()) {
            if (parent.get().equals(of)) {
                return true;
            }
        }
        return false;
    }
}
