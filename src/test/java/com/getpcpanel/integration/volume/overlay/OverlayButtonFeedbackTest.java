package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.ButtonFeedbackEvent;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.IconService;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.commands.command.ButtonAction;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDevice;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.util.image.ArgbImage;

class OverlayButtonFeedbackTest {
    private static final String SERIAL = "serial-1";

    private final List<OverlayContent> shown = new ArrayList<>();
    private Save save;
    private SaveService saveService;
    private BaseLayerService baseLayer;
    private Overlay overlay;

    @BeforeEach
    void setUp() {
        shown.clear();
        save = new Save();
        save.setOverlayEnabled(true);
        saveService = mock(SaveService.class);
        baseLayer = mock(BaseLayerService.class);
        when(saveService.get()).thenReturn(save);
        overlay = new Overlay(saveService, mock(IconService.class), null, null, null, null, null, baseLayer, new CapturingPresenter());
    }

    @Test
    void buttonFeedbackIsOnByDefault() {
        assertTrue(new Save().isOverlayButtonFeedback());
    }

    @Test
    void showsTheTextOfWhatTheButtonDid() {
        overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, 2, "Spotify · Muted", null));

        assertEquals(1, shown.size());
        assertEquals("Spotify · Muted", shown.getFirst().name());
        assertEquals(-1f, shown.getFirst().value());
    }

    @Test
    void showsWhatAShortcutDidWithoutTheSettingsOfAControl() {
        when(saveService.getProfile(SERIAL)).thenReturn(Optional.of(new Profile("p", DeviceType.PCPANEL_MINI)));

        overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, PCPanelControlEvent.SHORTCUT, "Spotify · Muted", null));
        overlay.onButtonFeedback(new ButtonFeedbackEvent("", PCPanelControlEvent.SHORTCUT, "Discord · Muted", null));

        assertEquals(List.of("Spotify · Muted", "Discord · Muted"), shown.stream().map(OverlayContent::name).toList());
        verifyNoInteractions(baseLayer);
    }

    @Test
    void showsThePictureTheActionGave() {
        var picture = new ArgbImage(1, 1, new int[] { 0xFFFF0000 });

        overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, 2, "Toggle Mute", null).withIcon(picture));

        assertEquals(picture, shown.getFirst().icon());
    }

    @Test
    void showsALevelAsTheBar() {
        overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, 2, "Spotify", 0.3f));

        assertEquals(0.3f, shown.getFirst().value());
    }

    @Test
    void showsNothingWhenButtonFeedbackIsOff() {
        save.setOverlayButtonFeedback(false);

        overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, 2, "Spotify · Muted", null));

        assertTrue(shown.isEmpty());
    }

    @Test
    void showsNothingWhenTheOverlayIsOff() {
        save.setOverlayEnabled(false);

        overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, 2, "Spotify · Muted", null));

        assertTrue(shown.isEmpty());
    }

    @Test
    void showsNothingWhenTheButtonsOverlayIsOffAndElseForItsOwnTime() {
        var profile = new Profile("p", DeviceType.PCPANEL_PRO);
        when(saveService.getProfile(SERIAL)).thenReturn(Optional.of(profile));
        var setting = new KnobSetting();
        when(baseLayer.effectiveKnobSetting(SERIAL, profile, 2)).thenReturn(setting);

        setting.setOverlaySeconds(0);
        overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, 2, "Spotify · Muted", null));
        assertTrue(shown.isEmpty());

        setting.setOverlaySeconds(5);
        overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, 2, "Spotify · Muted", null));
        assertEquals(5, shown.getFirst().seconds());
    }

    @Test
    void aTypedOverlayTextOnTheButtonWins() {
        var commands = new Commands(List.of(new TypedOverlayText("Mic off")), CommandsType.allAtOnce);

        TemplateContext.run(buttonScope(2, commands),
                () -> overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, 2, "Spotify · Muted", null)));

        assertTrue(shown.isEmpty());
    }

    @Test
    void aTypedOverlayTextOnAnotherButtonDoesNotSuppress() {
        var commands = new Commands(List.of(new TypedOverlayText("Mic off")), CommandsType.allAtOnce);

        TemplateContext.run(buttonScope(3, commands),
                () -> overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, 2, "Spotify · Muted", null)));

        assertEquals(1, shown.size());
    }

    @Test
    void theDefaultDeviceNameIsNotATypedOverlayText() {
        // Set default device derives its overlay text from the device it switches to; that is what the feedback shows.
        var commands = new Commands(List.of(new DefaultDeviceWithName()), CommandsType.allAtOnce);

        TemplateContext.run(buttonScope(2, commands),
                () -> overlay.onButtonFeedback(new ButtonFeedbackEvent(SERIAL, 2, "Default: Headphones", null)));

        assertEquals("Default: Headphones", shown.getFirst().name());
    }

    private static TemplateScope buttonScope(int button, Commands commands) {
        return new TemplateScope(SERIAL, button, true, commands, null, null, null);
    }

    private class CapturingPresenter extends OverlayPresenter {
        CapturingPresenter() {
            super(List.of());
        }

        @Override
        void show(OverlayContent content) {
            shown.add(content);
        }
    }

    private static final class TypedOverlayText extends Command implements ButtonAction {
        private final String text;

        TypedOverlayText(String text) {
            this.text = text;
        }

        @Override
        public void execute() {
        }

        @Override
        public @Nullable String getOverlayText() {
            return text;
        }

        @Override
        public String buildLabel() {
            return "";
        }
    }

    private static final class DefaultDeviceWithName extends CommandVolumeDefaultDevice {
        DefaultDeviceWithName() {
            super("device-1");
        }

        @Override
        public @Nullable String getOverlayText() {
            return "Headphones";
        }
    }
}
