package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.device.feedback.ShownText;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.midi.template.TemplatePicture;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Case;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Look;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Shows;
import com.getpcpanel.device.provider.midi.virtual.VirtualTemplate;
import com.getpcpanel.profile.Save;
import com.getpcpanel.integration.volume.overlay.OverlayTheme;
import com.getpcpanel.util.image.PngEncoder;
import com.getpcpanel.util.image.ArgbImage;
import com.sun.jna.Platform;

import tools.jackson.databind.json.JsonMapper;

class VirtualDevicePictureTest {
    private static final OverlayPlace.Rect SCREEN = new OverlayPlace.Rect(0, 0, 1920, 1040);

    @TempDir Path folder;

    private MidiTemplate xTouch() {
        return new MidiTemplateRegistry("midi-templates", folder).find("behringer-x-touch-one-mc").orElseThrow();
    }

    private static OverlayColors colors(boolean light) {
        var save = new Save();
        save.setOverlayControlsTheme(light ? OverlayTheme.LIGHT : OverlayTheme.DARK);
        return OverlayColors.ofControls(save);
    }

    private static VirtualDevicePicture picture(MidiTemplate template, boolean light, float size) {
        return new VirtualDevicePicture("Desk mixer", template, colors(light), "Segoe UI", size, 1, SCREEN);
    }

    /** Some state of the device, another one for each seed. */
    private static Look look(MidiTemplate template, int seed, boolean light) {
        var random = new Random(seed);
        var levels = new HashMap<String, Double>();
        var outputs = new HashMap<String, Integer>();
        var texts = new HashMap<String, ShownText>();
        var turns = new HashMap<String, Double>();
        var lit = new java.util.HashSet<String>();
        for (var control : template.controls()) {
            if (random.nextInt(3) == 0) {
                lit.add(control.id());
            }
            levels.put(control.id(), random.nextInt(4) / 3d);
            outputs.put(control.id(), random.nextInt(4) * 85);
            turns.put(control.id(), random.nextInt(4) * 40d);
            if (control.kind() == ControlKind.display) {
                texts.put(control.id(), new ShownText(List.of("Music  ", "  " + 10 * random.nextInt(9) + "%  "), List.of()));
            } else if (control.kind() == ControlKind.segmentDisplay) {
                texts.put(control.id(), new ShownText(List.of(), List.of(0x3F, 0x06 | 0x80, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, random.nextInt(128))));
            }
        }
        var held = template.controls().get(random.nextInt(template.controls().size())).id();
        return new Look(Set.of(), lit, levels, 0xFFFFB020, light, new Shows(outputs, texts, turns, Set.of(held)));
    }

    /** Only what changed is drawn again, and that leaves exactly what drawing all of it would. */
    @Test
    void aChangeLeavesThePictureAsIfAllOfItWereDrawn() {
        var template = xTouch();
        var live = new TemplatePicture.Live(template, 5.3, 9, y -> 0xFF16181D + y / 8, false);
        for (var seed = 0; seed < 12; seed++) {
            var function = seed % 5 == 4 ? "master" : "normal";
            live.show(function, look(template, seed, false));
            var fresh = new TemplatePicture.Live(template, 5.3, 9, y -> 0xFF16181D + y / 8, false);
            fresh.show(function, look(template, seed, false));
            assertArrayEquals(fresh.image().argb(), live.image().argb(), "state " + seed);
        }
    }

    @Test
    void oneControlTouchesOnlyItsOwnRows() {
        var template = xTouch();
        var sut = picture(template, false, 1);
        var look = look(template, 1, false);
        assertEquals(new VirtualDevicePicture.Rows(0, sut.height()), sut.show("normal", look));
        assertNull(sut.show("normal", look));
        var lit = new java.util.HashSet<>(look.lit());
        var play = template.controls().stream().filter(c -> c.id().equals("play")).findFirst().orElseThrow();
        if (!lit.remove(play.id())) {
            lit.add(play.id());
        }
        var rows = sut.show("normal", new Look(look.used(), lit, look.levels(), look.accent(), false, look.shows()));
        assertNotNull(rows);
        assertTrue(rows.count() <= (play.rect().h() + 2 * 24 / 3d) * sut.unit() + 8, rows.toString());
    }

    @Test
    void anotherIconOnAButtonIsDrawnThere() {
        var template = xTouch();
        var sut = picture(template, false, 1);
        var look = look(template, 1, false);
        sut.show("normal", look);
        var shows = look.shows();
        var faces = new Look(look.used(), look.lit(), look.levels(), look.accent(), false,
                new Shows(shows.outputs(), shows.texts(), shows.turns(), shows.held(), Map.of("play", new com.getpcpanel.device.feedback.ControlFace("pause", null))));
        var rows = sut.show("normal", faces);
        assertNotNull(rows);
        assertTrue(rows.count() < sut.height() / 3, rows.toString());
        assertNull(sut.show("normal", faces));
    }

    @Test
    void aPlaceOnItIsTheControlDrawnThereTheStripOrTheCross() {
        var template = xTouch();
        var sut = picture(template, false, 1);
        sut.show("normal", look(template, 1, false));
        var left = (sut.width() - (int) Math.round(template.layout().width() * sut.unit())) / 2;
        for (var control : TemplatePicture.shown(template, "normal")) {
            var x = (int) (left + (control.rect().x() + control.rect().w() / 2) * sut.unit());
            var y = (int) (30 + (control.rect().y() + control.rect().h() / 2) * sut.unit());
            assertEquals(control, sut.at(x, y).control(), control.id());
        }
        assertEquals("fader", at(sut, template, "fader"));
        sut.show("master", look(template, 1, false));
        assertEquals("master-fader", at(sut, template, "fader"));
        assertTrue(sut.at(sut.width() - 10, 10).close());
        assertEquals(VirtualDevicePicture.Hit.NOTHING, sut.at(60, 10));
        assertEquals(VirtualDevicePicture.Hit.NOTHING, sut.at(-1, 200));
    }

    private static String at(VirtualDevicePicture picture, MidiTemplate template, String id) {
        var rect = template.controls().stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow().rect();
        var left = (picture.width() - (int) Math.round(template.layout().width() * picture.unit())) / 2;
        return picture.at((int) (left + (rect.x() + rect.w() / 2) * picture.unit()), (int) (30 + (rect.y() + rect.h() / 2) * picture.unit())).control().id();
    }

    @Test
    void itGrowsWithItsSizeAndNeverOutOfTheScreen() {
        var usual = picture(xTouch(), false, 1);
        var small = picture(xTouch(), false, 0.5f);
        assertEquals(0.5, small.unit() / usual.unit(), 0.001);
        var most = picture(xTouch(), false, 2);
        assertTrue(most.height() <= SCREEN.height(), "height " + most.height());
        assertTrue(most.height() > usual.height());
    }

    /** A device of a few controls gets large ones: its case has more room around it then, and the name stays whole. */
    @Test
    void aSmallDeviceIsNeverDrawnOverItsName() throws IOException {
        var out = Files.createDirectories(Path.of("target", "virtual-device"));
        var json = """
                { "formatVersion": 1, "id": "small", "name": "Small", "layout": { "width": 40, "height": 60 },
                  "controls": [ { "id": "fader", "kind": "fader", "rect": { "x": 15, "y": 0, "w": 10, "h": 45 } },
                                { "id": "mute", "kind": "button", "rect": { "x": 0, "y": 48, "w": 40, "h": 12 } } ] }""";
        var template = JsonMapper.builderWithJackson2Defaults().build().readValue(json, MidiTemplate.class);
        for (var size : new float[] { 0.4f, 1, 2 }) {
            var sut = new VirtualDevicePicture("Small", template, colors(false), "Segoe UI", size, 1, new OverlayPlace.Rect(0, 0, 3840, 2080));
            var name = Arrays.copyOf(sut.pixels(), 30 * sut.width());
            sut.show("normal", new Look(Set.of(), Set.of("mute"), Map.of("fader", 1d), 0, false));
            assertArrayEquals(name, Arrays.copyOf(sut.pixels(), name.length), "size " + size);
            assertEquals("mute", sut.at(sut.width() / 2, sut.height() - (int) (3.33 * sut.unit()) - (int) (6 * sut.unit())).control().id());
            assertEquals(0, sut.pixels()[sut.width() * sut.height() - 1] >>> 24, "its corners stay round");
            Files.write(out.resolve("small-" + size + ".png"), PngEncoder.encode(new ArgbImage(sut.width(), sut.height(), sut.pixels().clone())));
        }
    }

    /** A fader's cap is wider than its track, and can be taken by all of it. */
    @Test
    void aFadersCapIsTheFaderAlsoNextToItsTrack() throws IOException {
        var json = """
                { "formatVersion": 1, "id": "narrow", "name": "Narrow", "layout": { "width": 60, "height": 100 },
                  "controls": [ { "id": "fader", "kind": "fader", "rect": { "x": 27, "y": 10, "w": 6, "h": 80 } } ] }""";
        var template = JsonMapper.builderWithJackson2Defaults().build().readValue(json, MidiTemplate.class);
        var fader = template.controls().stream().filter(c -> c.id().equals("fader")).findFirst().orElseThrow();
        var sut = picture(template, false, 1);
        var left = (sut.width() - (int) Math.round(template.layout().width() * sut.unit())) / 2;
        var x = (int) (left + (fader.rect().x() + fader.rect().w() / 2 + 4.5) * sut.unit());
        assertTrue(fader.rect().w() / 2 < 4.5);
        for (var level : new double[] { 0, 0.25, 1 }) {
            sut.show("normal", new Look(Set.of(), Set.of(), Map.of("fader", level), 0, false));
            var y = (int) (30 + (fader.rect().y() + fader.rect().h() * (1 - level)) * sut.unit());
            assertEquals(fader, sut.at(x, y).control(), "level " + level);
            var away = (int) (30 + (fader.rect().y() + fader.rect().h() * 0.5) * sut.unit());
            assertNull(sut.at(x, away).control(), "level " + level);
        }
    }

    /** Its colors are the app's, in dark and in light, whatever the colors of the overlay are. */
    @Test
    void itsCaseHasTheColorsOfHome() throws IOException {
        var styles = Files.readString(Path.of("src/main/webui/src/styles.scss"));
        for (var light : new boolean[] { false, true }) {
            var look = Case.of(light);
            assertEquals(token(styles, "dev-top", light), look.top());
            assertEquals(token(styles, "dev-bottom", light), look.bottom());
            assertEquals(token(styles, "line", light), look.edge());
            assertEquals(token(styles, "dev-print", light), look.print());
            var own = colors(light);
            var purple = new OverlayColors(light, 0xFF8040C0, 0xFF00FF00, 0xFF00FF00, 0xFF00FF00, 0xFF00FF00);
            var usual = new VirtualDevicePicture("Desk mixer", xTouch(), own, "Segoe UI", 1, 1, SCREEN);
            assertArrayEquals(usual.pixels(), new VirtualDevicePicture("Desk mixer", xTouch(), purple, "Segoe UI", 1, 1, SCREEN).pixels());
        }
    }

    private static int token(String styles, String name, boolean light) {
        var colors = Pattern.compile("--" + name + ":\\s*light-dark\\(#(\\w{6}), #(\\w{6})\\)").matcher(styles);
        assertTrue(colors.find(), name);
        return 0xFF000000 | Integer.parseInt(colors.group(light ? 1 : 2), 16);
    }

    /** For a look at it: {@code target/virtual-device}. */
    @Test
    void isDrawnInDarkAndLight() throws IOException {
        var out = Files.createDirectories(Path.of("target", "virtual-device"));
        for (var light : new boolean[] { false, true }) {
            var sut = picture(xTouch(), light, 1);
            sut.show("normal", look(xTouch(), 3, light));
            var image = new ArgbImage(sut.width(), sut.height());
            for (var i = 0; i < image.argb().length; i++) {
                image.argb()[i] = sut.pixels()[i]; // opaque but for its edge
            }
            Files.write(out.resolve(light ? "light.png" : "dark.png"), PngEncoder.encode(image));
            assertEquals(0xFF, sut.pixels()[sut.width() * (sut.height() / 2) + sut.width() / 2] >>> 24);
        }
    }

    /** The picture of the website and the release notes, {@code target/virtual-device/desk-mixer.png}: make it anew from this when the template changes, on Linux or macOS, where it has two pixels to a unit. */
    @Test
    void theDeskMixerInUse() throws IOException {
        var template = VirtualTemplate.of(new MidiTemplateRegistry("midi-templates", folder).find("desk-mixer").orElseThrow());
        var codec = new MidiTemplateCodec(template);
        var texts = Map.of("display1", codec.shownText("display1", "Music\n62%"), "display2", codec.shownText("display2", "Chat\n80%"),
                "display3", codec.shownText("display3", "Game\n45%"), "display4", codec.shownText("display4", "Browser\n70%"),
                "clock", codec.shownText("clock", "22:23:42"));
        var levels = Map.of("fader1", 0.62, "fader2", 0.8, "fader3", 0.45, "fader4", 0.7, "volume", 0.55, "knob1", 0.75, "knob2", 0.5, "knob3", 0.35, "knob4", 0.9);
        var rings = Map.of("knob1", 191, "knob2", 128, "knob3", 89, "knob4", 230);
        var lit = Set.of("mute2", "play", "mic");
        assertEquals(List.of(), Stream.of(texts.keySet(), levels.keySet(), rings.keySet(), lit).flatMap(Set::stream)
                                      .filter(id -> template.controls().stream().noneMatch(control -> control.id().equals(id))).toList());
        var scale = Platform.isWindows() ? 1 : 2;
        var sut = new VirtualDevicePicture(template.name(), template, colors(false), "Segoe UI", 1, scale, new OverlayPlace.Rect(0, 0, 3840, 2080));
        sut.show("normal", new Look(Set.of(), lit, levels, 0xFFFFB020, false, new Shows(rings, texts, Map.of("jog", 0d), Set.of())));
        var out = Files.createDirectories(Path.of("target", "virtual-device"));
        Files.write(out.resolve("desk-mixer.png"), PngEncoder.encode(new ArgbImage(sut.width(), sut.height(), sut.pixels().clone())));
    }
}
