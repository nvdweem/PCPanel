package com.getpcpanel.integration.volume.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;

import org.junit.jupiter.api.Test;

class WebViewHostTest {
    private static final String WEBVIEW = "\"C:\\Program Files (x86)\\Microsoft\\EdgeWebView\\Application\\158.0.4370.61\\msedgewebview2.exe\"";

    @Test
    void readsTheAppFromAWebViewCommandLine() {
        assertEquals("ms-teams.exe", WebViewHost.nameIn(WEBVIEW + " --type=utility --utility-sub-type=audio.mojom.AudioService"
                + " --user-data-dir=\"C:\\Users\\me\\AppData\\Local\\Packages\\MSTeams_8wekyb3d8bbwe\\LocalCache\\Microsoft\\MSTeams\\EBWebView\""
                + " --webview-exe-name=ms-teams.exe --webview-exe-version=26334.1703.5459.7547 --embedded-browser-webview=1"));
    }

    @Test
    void readsAQuotedAppName() {
        assertEquals("My App.exe", WebViewHost.nameIn(WEBVIEW + " \"--webview-exe-name=My App.exe\" --embedded-browser-webview=1"));
    }

    @Test
    void anythingElseHasNoApp() {
        assertNull(WebViewHost.nameIn("\"C:\\Users\\me\\AppData\\Local\\Discord\\app-1.0.9200\\Discord.exe\" --type=renderer"));
        assertNull(WebViewHost.nameIn(null));
    }

    @Test
    void anAppThatIsNoAncestorIsKnownByName() {
        assertEquals(new File("ms-teams.exe"), WebViewHost.locate((int) ProcessHandle.current().pid(), "ms-teams.exe"));
    }
}
