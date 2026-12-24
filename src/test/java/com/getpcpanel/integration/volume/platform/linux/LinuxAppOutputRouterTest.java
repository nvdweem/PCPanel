package com.getpcpanel.integration.volume.platform.linux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.util.os.CannedProcessHelper;


class LinuxAppOutputRouterTest {
    private static final String SINK_INPUTS = """
            Sink Input #42
            \tDriver: PipeWire
            \tSink: 1
            \tProperties:
            \t\tapplication.name = "Spotify"
            \t\tapplication.process.binary = "spotify"
            Sink Input #43
            \tDriver: PipeWire
            \tSink: 1
            \tProperties:
            \t\tapplication.name = "Firefox"
            \t\tapplication.process.binary = "firefox"
            Sink Input #44
            \tDriver: PipeWire
            \tSink: 1
            \tProperties:
            \t\tapplication.name = "Spotify"
            \t\tapplication.process.binary = "spotify"
            """;
    private static final String SINKS = """
            Sink #1
            \tName: alsa_output.pci
            \tDescription: Speakers
            Sink #2
            \tName: alsa_output.usb
            \tDescription: USB Headset
            """;
    private static final String INFO = """
            Server Name: PulseAudio (on PipeWire 1.0.5)
            Default Sink: alsa_output.pci
            Default Source: alsa_input.pci
            """;

    private List<String> issued;
    private LinuxAppOutputRouter sut;

    @BeforeEach
    void setUp() {
        issued = Collections.synchronizedList(new ArrayList<>());

        var wrapper = new PulseAudioWrapper();
        wrapper.processHelper = new CannedProcessHelper() {
            @Override
            protected String answer(String line) {
                issued.add(line);
                return switch (line) {
                    case "pactl list sink-inputs" -> SINK_INPUTS;
                    case "pactl list sinks" -> SINKS;
                    case "pactl info" -> INFO;
                    default -> "";
                };
            }
        };
        sut = new LinuxAppOutputRouter();
        sut.pactl = wrapper;
    }

    private List<String> moves() {
        return issued.stream().filter(c -> c.startsWith("pactl move-sink-input")).toList();
    }

    @Test
    void movesEveryStreamOfTheAppToTheDevice() {
        var result = sut.route(Set.of("spotify.exe"), "alsa_output.usb");

        assertEquals(List.of("pactl move-sink-input 42 alsa_output.usb", "pactl move-sink-input 44 alsa_output.usb"), moves());
        assertEquals("USB Headset", result);
    }

    @Test
    void noDeviceMovesTheAppToTheDefaultOutput() {
        var result = sut.route(Set.of("spotify.exe"), null);

        assertEquals(List.of("pactl move-sink-input 42 alsa_output.pci", "pactl move-sink-input 44 alsa_output.pci"), moves());
        assertEquals("Speakers", result);
    }

    @Test
    void refusesAnInput() {
        assertNull(sut.route(Set.of("spotify.exe"), "in_alsa_input.pci"));
        assertEquals(List.of(), moves());
    }

    @Test
    void nothingWhenTheAppIsNotPlaying() {
        assertNull(sut.route(Set.of("vlc"), "alsa_output.usb"));
        assertEquals(List.of(), moves());
    }
}
