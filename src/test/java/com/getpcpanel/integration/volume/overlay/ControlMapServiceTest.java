package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.IconService;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.midi.template.TemplateDescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceDisconnectedEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.device.provider.pcpanel.ProVisualColorsService;
import com.getpcpanel.integration.keyboard.command.CommandMedia;
import com.getpcpanel.integration.keyboard.command.CommandMedia.VolumeButton;
import com.getpcpanel.integration.volume.overlay.ControlMap.Line;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.shortcuts.ShortcutPressEvent;
import com.getpcpanel.util.image.PngEncoder;

/** What is told of each control, and when it shows. */
class ControlMapServiceTest {
    private static final String SERIAL = "serial";
    private static final Duration TEN = Duration.ofSeconds(10);

    private Profile profile;
    private Overlay overlay;
    private DeviceHolder devices;
    private ControlMapService sut;

    @BeforeEach
    void setUp() {
        var pro = DescriptorFactory.forType(DeviceType.PCPANEL_PRO);
        profile = new Profile("Main", DeviceType.PCPANEL_PRO);
        overlay = mock(Overlay.class);
        devices = mock(DeviceHolder.class);
        sut = new ControlMapService();
        sut.overlay = overlay;
        sut.devices = devices;
        sut.reasons = mock(LightReason.class);
        sut.drawings = mock(MidiTemplateRegistry.class);
        sut.proColors = new ProVisualColorsService();
        sut.icons = mock(IconService.class);
        sut.save = mock(SaveService.class);
        when(sut.save.getProfile(SERIAL)).thenReturn(Optional.of(profile));
        sut.baseLayer = new BaseLayerService();
        connect(pro);
    }

    private void connect(DeviceDescriptor descriptor) {
        var device = mock(Device.class);
        when(device.descriptor()).thenReturn(descriptor);
        when(device.getSerialNumber()).thenReturn(SERIAL);
        when(device.getDisplayName()).thenReturn("Desk");
        when(devices.getDevice(SERIAL)).thenReturn(Optional.of(device));
    }

    private static Commands media(VolumeButton button) {
        return new Commands(List.<Command>of(new CommandMedia(button, List.of(), false)), CommandsType.allAtOnce);
    }

    @Test
    void aProIsLaidOutAsItIs() {
        var map = sut.of(SERIAL);
        assertEquals(List.of(5, 4), map.rows().stream().map(List::size).toList());
        assertEquals("Desk", map.title());
        assertEquals("Main", map.subtitle());
    }

    @Test
    void tellsEveryWayToUseAControl() {
        profile.setButtonData(0, media(VolumeButton.playPause));
        profile.getDblButtonData().put(0, media(VolumeButton.next));
        profile.getHoldButtonData().put(0, media(VolumeButton.stop));
        profile.getKnobSettings(0).setHoldOverlayName("Quiet");

        assertEquals(List.of(new Line("Press", "Play / pause"), new Line("Double", "Next track"), new Line("Hold", "Quiet")),
                sut.of(SERIAL).rows().getFirst().getFirst().lines());
    }

    @Test
    void aDrawnDeviceListsOnlyWhatDoesSomething() throws IOException {
        var template = MidiTemplate.read(
                Files.readString(Path.of("src/main/resources/midi-templates/behringer-x-touch-one-mc.json")));
        var indices = new LinkedHashMap<String, Integer>();
        TemplateDescriptorFactory.assignIndices(template, indices, 0);
        var descriptor = TemplateDescriptorFactory.build("midi", "X-TOUCH ONE", template, indices);
        connect(descriptor);
        when(sut.drawings.find(template.id())).thenReturn(Optional.of(template));
        var labels = List.of("F1", "F2", "Mute", "Play", "Stop", "Encoder", "Record", "Marker");
        descriptor.layout().items().stream().filter(i -> labels.contains(i.label())).forEach(i -> {
            profile.setButtonData(i.index(), media(VolumeButton.playPause));
            profile.getHoldButtonData().put(i.index(), media(VolumeButton.next));
        });

        var map = sut.of(SERIAL);

        assertEquals(List.of("Encoder", "Mute", "F1", "F2", "Marker", "Stop", "Play", "Record"), map.rows().getFirst().stream().map(ControlMap.Control::label).toList());
        var picture = ControlMapRenderer.draw(map, new Save(), 1, 1, 1920, 1040);
        Files.createDirectories(Path.of("target/control-map"));
        Files.write(Path.of("target/control-map/x-touch-one.png"), PngEncoder.encode(ControlMapRendererTest.image(picture)));
    }

    /** A picture to look at, of a device with something on every control. */
    @Test
    void aDrawnDeviceInFullUse() throws IOException {
        var template = MidiTemplate.read(Files.readString(Path.of("src/main/resources/midi-templates/behringer-x-touch-one-mc.json")));
        var indices = new LinkedHashMap<String, Integer>();
        TemplateDescriptorFactory.assignIndices(template, indices, 0);
        var descriptor = TemplateDescriptorFactory.build("midi", "X-TOUCH ONE", template, indices);
        connect(descriptor);
        when(sut.drawings.find(template.id())).thenReturn(Optional.of(template));
        var names = List.of("Play / pause", "Mute Discord · voice", "Scene Starting soon", "Next track", "Turn on desk lamp", "Mute yourself", "Open Firefox",
                "Profile Streaming", "Screenshot", "Start recording", "Run backup.sh", "Bank Editing");
        var inputs = descriptor.layout().items().stream().filter(i -> ControlMapRenderer.isInput(i.kind()) && !i.silent()).toList();
        for (var i = 0; i < inputs.size(); i++) {
            var index = inputs.get(i).index();
            profile.setButtonData(index, media(VolumeButton.playPause));
            profile.getKnobSettings(index).setOverlayName(names.get(i % names.size()));
            if (i % 5 == 0) {
                profile.getHoldButtonData().put(index, media(VolumeButton.next));
            }
        }
        var picture = ControlMapRenderer.draw(sut.of(SERIAL), new Save(), 1, 1, 1920, 1040);
        Files.createDirectories(Path.of("target/control-map"));
        Files.write(Path.of("target/control-map/x-touch-one-full.png"), PngEncoder.encode(ControlMapRendererTest.image(picture)));
        assertTrue(picture.height() <= 1040);
    }

    @Test
    void anotherPressHidesIt() {
        sut.toggle(SERIAL, 1, false, 1f, TEN);
        verify(overlay).showMap(any(), org.mockito.ArgumentMatchers.eq(1f), org.mockito.ArgumentMatchers.eq(TEN));
        when(overlay.isMapShowing()).thenReturn(true);
        sut.toggle(SERIAL, 1, false, 1f, TEN);
        verify(overlay).hideMap();
    }

    @Test
    void showsForAsLongAsTheButtonIsHeld() {
        sut.onButton(new ButtonPressEvent(SERIAL, 1, true));
        sut.toggle(SERIAL, 1, true, 1f, TEN);
        verify(overlay).showMap(any(), org.mockito.ArgumentMatchers.eq(1f), org.mockito.ArgumentMatchers.isNull());

        sut.onButton(new ButtonPressEvent(SERIAL, 2, true));
        sut.onButton(new ButtonPressEvent(SERIAL, 2, false));
        verify(overlay, never()).hideMap();
        sut.onButton(new ButtonPressEvent(SERIAL, 1, false));
        verify(overlay).hideMap();
    }

    @Test
    void showsForAsLongAsAShortcutIsHeld() {
        sut.onShortcut(new ShortcutPressEvent(SERIAL, true));
        sut.toggle(SERIAL, PCPanelControlEvent.SHORTCUT, true, 1f, TEN);
        verify(overlay, never()).hideMap();
        sut.onShortcut(new ShortcutPressEvent(SERIAL, false));
        verify(overlay).hideMap();
    }

    @Test
    void aShortPressOfAShortcutLeavesNothingBehind() {
        sut.onShortcut(new ShortcutPressEvent(SERIAL, true));
        sut.onShortcut(new ShortcutPressEvent(SERIAL, false));
        sut.toggle(SERIAL, PCPanelControlEvent.SHORTCUT, true, 1f, TEN);
        verify(overlay, never()).showMap(any(), org.mockito.ArgumentMatchers.anyFloat(), any());
    }

    @Test
    void aButtonThatIsUpAlreadyShowsItForAWhile() {
        sut.toggle(SERIAL, 1, true, 1f, TEN);
        verify(overlay).showMap(any(), org.mockito.ArgumentMatchers.eq(1f), org.mockito.ArgumentMatchers.eq(TEN));
    }

    @Test
    void goesWithItsDevice() {
        sut.toggle(SERIAL, 1, false, 1f, null);
        sut.onDisconnected(new DeviceDisconnectedEvent(SERIAL));
        verify(overlay).hideMap();
        when(devices.getDevice(SERIAL)).thenReturn(Optional.empty());
        assertNull(sut.of(SERIAL));
    }
}
