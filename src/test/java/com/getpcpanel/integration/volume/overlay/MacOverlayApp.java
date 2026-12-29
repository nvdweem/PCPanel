package com.getpcpanel.integration.volume.overlay;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import com.getpcpanel.profile.Save;
import com.getpcpanel.util.tray.mac.MacEventLoop;

/** A program with only the overlay, for {@link MacOverlayDesktopTest}: each line it reads is a place to show it at. */
final class MacOverlayApp {
    static final Duration VISIBLE = Duration.ofSeconds(8);

    private MacOverlayApp() {
    }

    static Save look(OverlayPosition position) {
        var save = new Save();
        save.setOverlayPosition(position);
        save.setOverlayPadding(0);
        save.setOverlayBackgroundColor("#ff00ff");
        save.setOverlayWindowCornerRounding(0);
        return save;
    }

    public static void main(String[] args) throws InterruptedException {
        var overlay = new OverlayPresenter(List.of(new MacOverlaySurface()), VISIBLE);
        var input = new Thread(() -> {
            try (var lines = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                String place;
                while ((place = lines.readLine()) != null) {
                    overlay.setStyles(look(OverlayPosition.valueOf(place)));
                    overlay.show(new OverlayContent(0.5f, null, "Spotify é 日本", null));
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
            Runtime.getRuntime().halt(0);
        }, "overlay test input");
        input.start();
        MacEventLoop.run();
    }
}
