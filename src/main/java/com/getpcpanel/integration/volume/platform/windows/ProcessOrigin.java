package com.getpcpanel.integration.volume.platform.windows;

import java.io.File;

import javax.annotation.Nullable;

/**
 * What a process playing sound is to its app, read from its command line once: its {@link ProcessRoles role}, and for a
 * WebView2 process the {@link WebViewHost app it runs for}.
 */
record ProcessOrigin(String role, @Nullable File host) {
    static final ProcessOrigin MAIN = new ProcessOrigin(ProcessRoles.MAIN, null);

    static ProcessOrigin of(int pid) {
        var commandLine = ProcessCommandLine.of(pid);
        return new ProcessOrigin(ProcessRoles.classify(commandLine), WebViewHost.of(pid, commandLine).orElse(null));
    }

    static ProcessOrigin role(String role) {
        return new ProcessOrigin(role, null);
    }
}
