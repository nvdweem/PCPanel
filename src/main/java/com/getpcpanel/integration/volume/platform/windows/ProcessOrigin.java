package com.getpcpanel.integration.volume.platform.windows;

import java.io.File;

import javax.annotation.Nullable;

/**
 * What a process playing sound is to its app, read once: its {@link ProcessRoles role}, and for a WebView2 process the
 * {@link WebViewHost app it runs for} with that app's {@link ProductName product name}.
 */
record ProcessOrigin(String role, @Nullable File host, @Nullable String hostName) {
    static final ProcessOrigin MAIN = new ProcessOrigin(ProcessRoles.MAIN, null);

    ProcessOrigin(String role, @Nullable File host) {
        this(role, host, null);
    }

    static ProcessOrigin of(int pid) {
        var commandLine = ProcessCommandLine.of(pid);
        var host = WebViewHost.of(pid, commandLine).orElse(null);
        return new ProcessOrigin(ProcessRoles.classify(commandLine), host, ProductName.of(host));
    }

    static ProcessOrigin role(String role) {
        return new ProcessOrigin(role, null);
    }
}
