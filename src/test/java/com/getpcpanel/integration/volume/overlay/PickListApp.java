package com.getpcpanel.integration.volume.overlay;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

import org.mockito.Mockito;

import com.getpcpanel.integration.volume.overlay.PickListOverlay.Content;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Listener;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.PickList;
import com.getpcpanel.integration.volume.overlay.PickListOverlay.Row;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.tray.mac.MacEventLoop;
import com.sun.jna.Platform;

/** A program with only a list to pick from, for {@link PickListDesktopTest}. It reads {@code open} and {@code highlight <row>}, and tells what is done. */
final class PickListApp {
    private PickListApp() {
    }

    static Content content() {
        var rows = new ArrayList<Row>();
        for (var i = 0; i < 20; i++) {
            rows.add(new Row("App number " + i, i < 3 ? "Playing" : "", i == 2));
        }
        return new Content("Choose the app for Knob 1", "Turn the dial to move, press it to choose.", rows, 2);
    }

    public static void main(String[] args) throws Exception {
        var lists = new PickListOverlay();
        lists.save = Mockito.mock(SaveService.class);
        Mockito.when(lists.save.get()).thenReturn(new Save());
        lists.windows = () -> new ToldPointerWindow(PointerWindow.ofThisSystem());
        var input = new Thread(() -> {
            try (var lines = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                MacEventLoop.await();
                PickList open = null;
                String line;
                while ((line = lines.readLine()) != null) {
                    if (line.startsWith("open")) {
                        ToldPointerWindow.frames.set(0);
                        open = lists.open(content(), new Told());
                    } else if (open != null) {
                        open.highlight(Integer.parseInt(line.split(" ")[1]));
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
            Runtime.getRuntime().halt(0);
        }, "test input");
        input.start();
        if (Platform.isMac()) {
            MacEventLoop.run();
        } else {
            input.join();
        }
    }

    private static final class Told implements Listener {
        @Override
        public void highlighted(int index) {
            ToldPointerWindow.tell("highlighted " + index);
        }

        @Override
        public void chosen(int index) {
            ToldPointerWindow.tell("chosen " + index);
        }

        @Override
        public void cancelled() {
            ToldPointerWindow.tell("cancelled");
        }

        @Override
        public void unavailable() {
            ToldPointerWindow.tell("unavailable");
        }
    }
}
