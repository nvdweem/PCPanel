package com.getpcpanel.release;

import java.nio.file.Path;
import java.util.List;

import one.util.streamex.StreamEx;

/** Ref names holding shell syntax, most of which would create a marker file if any of it were run. */
final class HostileRefs {
    private HostileRefs() {
    }

    static List<String> of(String start, Path marker) {
        var touch = "touch " + marker.toString().replace('\\', '/');
        return StreamEx.of(" with spaces", "$(" + touch + ")", "`" + touch + "`", ";" + touch, "\";" + touch + ";\"", "';" + touch + ";'", "|" + touch, "&&" + touch, "$HOME", "\nversion=9")
                       .map(start::concat).toList();
    }
}
