package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.pcpanel.PanelDesign;
import com.getpcpanel.integration.volume.overlay.ControlMap.Control;
import com.getpcpanel.integration.volume.overlay.ControlMap.Kind;
import com.getpcpanel.integration.volume.overlay.ControlMap.Line;
import com.getpcpanel.integration.volume.overlay.ControlMap.State;
import com.getpcpanel.profile.Save;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PngEncoder;
import com.sun.jna.Platform;

/** The device with what its controls do fits the screen. The pictures are in {@code target/control-map}, to look at. */
class ControlMapRendererTest {
    private static final ControlMap.Logo LOGO = new ControlMap.Logo("#FFB020", new State("Memory 41 %", "#FFB020"));

    private static Control control(Kind kind, String color, float level, String... lines) {
        return new Control(kind, "", color, List.of(), level, null, IntStream.range(0, lines.length / 2).mapToObj(i -> new Line(lines[2 * i], lines[2 * i + 1])).toList(), null, null);
    }

    private static Control showing(String state, Control c) {
        return new Control(c.kind(), c.label(), c.color(), c.segments(), c.level(), c.icon(), c.lines(), new State(state, c.color()), null);
    }

    private static ControlMap pro() {
        return new ControlMap("PCPanel Pro", "Gaming  ·  Alice", List.of(
                List.of(control(Kind.KNOB, "#36C5F0", 0.7f, "", "Spotify", "Press", "Play / pause", "Double", "Next track"),
                        showing("Muted", control(Kind.KNOB, "#FF3B30", 0.4f, "", "Discord · voice", "Press", "Mute yourself"))),
                List.of(control(Kind.KNOB, "#2ECC71", 1, "", "Focused app", "Press", "Mute focused app"),
                        showing("CPU load 63 %", control(Kind.KNOB, "#F2C230", 0.2f, "", "Chrome", "Press", "Mute Chrome")),
                        control(Kind.KNOB, "#7A5CFF", 0.5f, "", "Brightness", "Press", "Show what the controls do")),
                List.of(control(Kind.SLIDER, "#36C5F0", 0.8f, "", "Headphones"),
                        control(Kind.SLIDER, "#36C5F0", 0.3f, "", "Game"),
                        showing("GPU load 91 %", control(Kind.SLIDER, "#FF6A3D", 0.1f, "", "Microphone")),
                        control(Kind.SLIDER, null, 0.5f))), null, null, PanelDesign.of("PCPANEL_PRO"), LOGO);
    }

    /** Every control with all it can do. */
    private static ControlMap full() {
        var knob = showing("CPU load 63 %", control(Kind.KNOB, "#36C5F0", 0.6f, "", "chrome, firefox +4", "Press", "Mute Discord · voice and Spotify", "Double", "Next track", "Hold", "Profile Streaming"));
        var slider = showing("GPU load 91 %", control(Kind.SLIDER, "#2ECC71", 0.6f, "", "chrome, firefox +4"));
        return new ControlMap("PCPanel Pro in full use", "Gaming", List.of(List.of(knob, knob), List.of(knob, knob, knob), List.of(slider, slider, slider, slider)), null, null, PanelDesign.of("PCPANEL_PRO"), LOGO);
    }

    private static ControlMap mini() {
        return new ControlMap("PCPanel Mini", "Gaming", List.of(List.of(
                control(Kind.KNOB, "#36C5F0", 0.7f, "", "Spotify", "Press", "Play / pause", "Hold", "Next track"),
                showing("Muted", control(Kind.KNOB, "#FF3B30", 0.4f, "", "Discord · voice", "Press", "Mute yourself")),
                control(Kind.KNOB, null, 0.2f),
                control(Kind.KNOB, "#2ECC71", 0.5f, "Press", "Show what the controls do"))), null, null, PanelDesign.of("PCPANEL_MINI"), null);
    }

    private static ControlMap deej() {
        return new ControlMap("deej", "Main", List.of(IntStream.range(0, 6).mapToObj(i -> control(Kind.SLIDER, null, i / 6f, "", i == 2 ? "chrome, firefox +4" : "Spotify")).toList()), null, null, null, null);
    }

    private static ControlMap drawn(double width, double height, int used) {
        var controls = IntStream.range(0, 40).mapToObj(i -> """
                {"id": "c%d", "label": "F%d", "kind": "%s", "rect": {"x": %s, "y": %s, "w": %s, "h": %s}}""".formatted(i, i, i == 0 ? "fader" : i < 5 ? "knob" : "button",
                4 + i % 5 * (width - 8) / 5, 4 + i / 5 * (height - 8) / 8, (width - 8) / 5 - 4, (height - 8) / 8 - 4)).collect(Collectors.joining(","));
        var template = MidiTemplate.read("""
                {"formatVersion": 1, "id": "test", "name": "Test", "layout": {"width": %s, "height": %s}, "controls": [%s]}""".formatted(width, height, controls));
        var items = IntStream.range(0, 40).mapToObj(i -> {
            var c = template.controls().get(i);
            return new DeviceLayout.Item(c.id(), c.kind().name(), i, c.rect().x(), c.rect().y(), c.rect().w(), c.rect().h(), null, c.label());
        }).toList();
        var shown = items.stream().limit(used).map(item -> new Control(Kind.BUTTON, item.label(), null, List.of(), -1, null,
                List.of(new Line("", "Mute Discord · voice"), new Line("Hold", "Profile Streaming")), null, item)).toList();
        return new ControlMap("Controller", "Main", List.of(shown), new DeviceLayout(width, height, items), template, null, null);
    }

    private static int[] draw(String name, ControlMap map, int width, int height) throws IOException {
        var picture = ControlMapRenderer.draw(map, new Save(), 1, 1, width, height);
        save(name, picture);
        return new int[] { picture.width(), picture.height() };
    }

    private static void save(String name, OverlayPicture picture) throws IOException {
        var folder = Files.createDirectories(Path.of("target/control-map"));
        Files.write(folder.resolve(name + ".png"), PngEncoder.encode(image(picture)));
    }

    /** The background is hardly see-through, so what is premultiplied looks the same. */
    static ArgbImage image(OverlayPicture picture) {
        return new ArgbImage(picture.pixelWidth(), picture.pixelHeight(), picture.pixels());
    }

    @Test
    void isLightOrDarkAsChosen() throws IOException {
        for (var map : List.of(pro(), mini(), deej(), drawn(200, 256, 12))) {
            for (var theme : List.of(OverlayTheme.LIGHT, OverlayTheme.DARK)) {
                var save = new Save();
                save.setOverlayTheme(theme == OverlayTheme.LIGHT ? OverlayTheme.DARK : OverlayTheme.LIGHT);
                save.setOverlayControlsTheme(theme);
                var picture = ControlMapRenderer.draw(map, save, 1, 1, 1920, 1040);
                save("theme-" + theme + "-" + map.title(), picture);
                var shade = image(picture).getRGB(picture.pixelWidth() / 2, 8) & 0xFF;
                assertEquals(theme == OverlayTheme.LIGHT, shade > 200, map.title());
            }
        }
    }

    @Test
    void isAsLargeAsAskedFor() {
        for (var map : List.of(pro(), mini(), drawn(200, 256, 40))) {
            var usual = ControlMapRenderer.draw(map, new Save(), 1, 1, 1920, 1040);
            var small = ControlMapRenderer.draw(map, new Save(), 0.5f, 1, 1920, 1040);
            assertEquals(0.5, small.height() / (double) usual.height(), 0.06, map.title());
        }
    }

    @Test
    void whatIsPointedAtStandsOut() throws IOException {
        for (var map : List.of(pro(), mini(), deej(), drawn(200, 256, 12))) {
            for (var scale : Platform.isWindows() ? new float[] { 1 } : new float[] { 1, 1.5f }) {
                var picture = ControlMapRenderer.draw(map, new Save(), 1, scale, 1920, 1040);
                var controls = map.rows().stream().flatMap(List::stream).toList();
                for (var i = 0; i < controls.size(); i++) {
                    var item = i;
                    var areas = picture.areas().stream().filter(area -> area.item() == item).toList();
                    assertEquals(controls.get(i).lines().isEmpty(), areas.isEmpty(), map.title() + " " + i);
                    if (areas.isEmpty()) {
                        continue;
                    }
                    assertTrue(areas.size() >= 2, "on the device, and what it does");
                    var pointed = picture.pointedAt(i);
                    for (var area : areas) {
                        var x = (int) (area.x() + area.width() / 2);
                        var y = (int) (area.y() + area.height() / 2);
                        assertEquals(i, picture.itemAt(x, y), map.title());
                        assertEquals(picture.pixels()[y * picture.pixelWidth() + x], pointed.pixels()[y * picture.pixelWidth() + x], "as it was");
                    }
                    assertEquals(picture.pixels()[0], pointed.pixels()[0], "the see-through corner stays");
                }
                save("pointed-" + map.title().replace(' ', '-') + "-" + scale, picture.pointedAt(1));
                assertSame(picture, picture.pointedAt(-1));
            }
        }
    }

    @Test
    void fitsTheScreen() throws IOException {
        for (var map : List.of(pro(), full(), mini(), deej(), drawn(200, 256, 40), drawn(400, 120, 40), drawn(200, 256, 0))) {
            for (var screen : new int[][] { { 1920, 1040 }, { 1366, 720 }, { 800, 560 } }) {
                var size = draw("fits-" + screen[0] + "-" + (map.layout() == null ? map.title().replace(' ', '-') : (int) map.layout().width() + "-" + map.rows().getFirst().size()), map, screen[0], screen[1]);
                assertTrue(size[0] <= screen[0] && size[1] <= screen[1], map.title() + " of " + size[0] + "x" + size[1] + " on " + screen[0] + "x" + screen[1]);
            }
        }
    }

    @Test
    void onlyGrowsWhenAskedTo() throws IOException {
        var usual = draw("usual", pro(), 1920, 1040);
        assertArrayEquals(usual, draw("tall", pro(), 3840, 2160), "a large screen has more room, not larger text");
        var large = ControlMapRenderer.draw(pro(), new Save(), 2, 1, 3840, 2160);
        assertEquals(2, large.height() / (double) usual[1], 0.1);
        assertTrue(ControlMapRenderer.draw(pro(), new Save(), 2, 1, 1920, 1040).height() <= 1040);
    }
}
