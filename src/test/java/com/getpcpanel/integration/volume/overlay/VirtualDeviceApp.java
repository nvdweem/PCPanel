package com.getpcpanel.integration.volume.overlay;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Look;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Shows;
import com.getpcpanel.integration.device.command.CommandShowVirtualDevice.Place;
import com.getpcpanel.profile.Save;
import com.getpcpanel.util.tray.mac.MacEventLoop;
import com.sun.jna.Platform;

/**
 * A program with only a virtual device's window, for {@link VirtualDeviceDesktopTest}. It reads {@code open}, {@code close} and
 * {@code frames}, and tells what is done on the device, and where its window is, in what the system measures the mouse in.
 */
final class VirtualDeviceApp {
    private VirtualDeviceApp() {
    }

    static MidiTemplate template() {
        return new MidiTemplateRegistry("midi-templates", Path.of("target", "no-user-templates")).find("behringer-x-touch-one-mc").orElseThrow();
    }

    public static void main(String[] args) throws Exception {
        var window = new VirtualDeviceWindow(() -> new ToldPointerWindow(PointerWindow.ofThisSystem()), new VirtualDevicePlace(Path.of(args[0])));
        var device = new Device();
        var input = new Thread(() -> {
            try (var lines = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                MacEventLoop.await();
                String line;
                while ((line = lines.readLine()) != null) {
                    if (line.startsWith("open")) {
                        window.open(new VirtualDeviceWindow.Request(device, Place.valueOf(line.split(" ")[1]), 1, null, OverlayColors.ofControls(new Save()), "Segoe UI"));
                    } else if ("close".equals(line)) {
                        window.close();
                    } else if ("size".equals(line)) {
                        ToldPointerWindow.tell("size " + Math.round(ToldPointerWindow.width / ToldPointerWindow.perUnit) + " " + Math.round(ToldPointerWindow.height / ToldPointerWindow.perUnit));
                    } else {
                        ToldPointerWindow.tell("frames " + ToldPointerWindow.frames.getAndSet(0));
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
            Runtime.getRuntime().halt(0);
        }, "test input");
        if (!Platform.isMac()) {
            input.start();
            input.join();
            return;
        }
        input.start();
        MacEventLoop.run();
    }

    private static final class Device implements VirtualDeviceWindow.Device {
        private final VirtualDeviceHand hand = new VirtualDeviceHand((control, gesture, value) -> ToldPointerWindow.tell(control.id() + " " + gesture + (value == null ? "" : " " + value)), control -> 0,
                System::nanoTime);

        @Override
        public String serial() {
            return "midi:virtual:test";
        }

        @Override
        public String name() {
            return "Desk mixer";
        }

        @Override
        public MidiTemplate template() {
            return VirtualDeviceApp.template();
        }

        @Override
        public String function() {
            return TemplateControl.NORMAL;
        }

        @Override
        public Look look(OverlayColors colors, VirtualDeviceHand hand) {
            var fader = template().controls().stream().filter(control -> "fader".equals(control.id())).findFirst().orElseThrow();
            return new Look(Set.of(), Set.of(), Map.of("fader", hand.standsAt(fader) / 255d), colors.bar(), false, new Shows(Map.of(), Map.of(), Map.of(), Set.of()));
        }

        @Override
        public VirtualDeviceHand hand() {
            return hand;
        }

        @Override
        public void open(TemplateControl control) {
            ToldPointerWindow.tell(control.id() + " opens");
        }

        @Override
        public void closed() {
            ToldPointerWindow.tell("closed");
        }
    }
}
