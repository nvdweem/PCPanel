package com.getpcpanel.util.os;

import java.util.List;

import org.apache.commons.lang3.StringUtils;

import one.util.streamex.StreamEx;

/** Windows' Program Files folders, where only administrators can write. */
public final class ProgramFiles {
    private ProgramFiles() {
    }

    public static List<String> folders() {
        return StreamEx.of("ProgramW6432", "ProgramFiles").map(System::getenv).nonNull().toList();
    }

    /** Whether {@code path} lies in one of {@code folders}. */
    public static boolean contains(List<String> folders, String path) {
        return StreamEx.of(folders).anyMatch(dir -> StringUtils.startsWithIgnoreCase(path, StringUtils.appendIfMissing(dir, "\\")));
    }
}
