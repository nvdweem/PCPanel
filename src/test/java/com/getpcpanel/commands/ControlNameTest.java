package com.getpcpanel.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.analogbands.command.CommandAnalogBands;
import com.getpcpanel.integration.device.command.CommandBrightness;
import com.getpcpanel.integration.discord.DiscordSelection;
import com.getpcpanel.integration.discord.command.CommandDiscordSelectedUserVolume;
import com.getpcpanel.integration.homeassistant.HaState;
import com.getpcpanel.integration.homeassistant.HomeAssistantStates;
import com.getpcpanel.integration.homeassistant.command.CommandHomeAssistantValue;
import com.getpcpanel.integration.obs.command.CommandObsSetSourceVolume;
import com.getpcpanel.integration.testutil.FakeCdi;
import com.getpcpanel.integration.voicemeeter.Voicemeeter;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterAdvanced;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterBasic;
import com.getpcpanel.integration.volume.command.CommandVolumeDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeFocus;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.output.command.CommandHttpRequest;

/** The texts a dial gives by itself: what it controls and nothing else, on the display and in the overlay alike. */
@ResourceLock("cdi")
class ControlNameTest {
    private static final String ACTION = "action: light.turn_on\ntarget:\n  entity_id: light.desk_lamp\ndata:\n  brightness_pct: {{ value }}";
    private ISndCtrl snd;
    private HomeAssistantStates states;
    private Voicemeeter voicemeeter;

    @BeforeEach
    void setUp() {
        snd = mock(ISndCtrl.class);
        states = mock(HomeAssistantStates.class);
        voicemeeter = mock(Voicemeeter.class);
        FakeCdi.register(ISndCtrl.class, snd);
        FakeCdi.register(HomeAssistantStates.class, states);
        FakeCdi.register(Voicemeeter.class, voicemeeter);
    }

    @AfterEach
    void tearDown() {
        FakeCdi.clear();
    }

    private static String nameOf(Command... commands) {
        return ControlName.of(new Commands(List.of(commands), CommandsType.allAtOnce), "serial", 0);
    }

    @Test
    void appsWithoutExe() {
        assertEquals("Spotify", nameOf(new CommandVolumeProcess(List.of("Spotify.exe"), "", true, null)));
        assertEquals("Spotify, chrome", nameOf(new CommandVolumeProcess(List.of("Spotify.exe", "chrome.exe"), "", false, null)));
        assertEquals("Discord · voice", nameOf(new CommandVolumeProcess(List.of("Discord.exe|renderer"), "", false, null)));
    }

    @Test
    void theFocusedAppElseTheAction() {
        assertEquals("Focused-app volume", nameOf(new CommandVolumeFocus(null)));

        when(snd.getFocusApplication()).thenReturn(new File("apps", "spotify.exe").getPath());
        assertEquals("spotify", nameOf(new CommandVolumeFocus(null)));
    }

    @ParameterizedTest
    @CsvSource({ "Speakers (Realtek(R) Audio),Speakers", "Headphones,Headphones", "(Odd),(Odd)", "HDMI (1) out,HDMI (1) out" })
    void theDevice(String name, String expected) {
        var device = mock(AudioDevice.class);
        when(device.name()).thenReturn(name);
        when(snd.defaultDeviceOnEmpty("")).thenReturn("id");
        when(snd.getDevice("id")).thenReturn(device);

        assertEquals(expected, nameOf(new CommandVolumeDevice("", true, null)));
    }

    @Test
    void aDeviceThatIsGoneIsNamedByItsAction() {
        assertEquals("Device volume", nameOf(new CommandVolumeDevice("gone", false, null)));
    }

    @Test
    void homeAssistantNamesTheEntityItReadsOrActsOn() {
        assertEquals("Desk lamp", nameOf(ha(ACTION, null)), "from its id until Home Assistant told the name");

        when(states.state(any(), eq("light.desk_lamp"))).thenReturn(new HaState("on", Map.of("friendly_name", "Bureaulamp")));
        when(states.state(any(), eq("light.shelf"))).thenReturn(new HaState("on", Map.of("friendly_name", "Shelf")));
        assertEquals("Bureaulamp", nameOf(ha(ACTION, null)));
        assertEquals("Shelf", nameOf(ha(ACTION, "light.shelf")));
        assertEquals("light.turn_on", nameOf(ha("action: light.turn_on\ndata:\n  brightness_pct: {{ value }}%", null)));
        assertEquals("Home Assistant — perform action with a value", nameOf(ha("", null)));
    }

    private static CommandHomeAssistantValue ha(String yaml, String readEntity) {
        return new CommandHomeAssistantValue(null, yaml, null, null, null, null, null, readEntity, null, null);
    }

    @Test
    void voicemeeterNamesTheStripByItsLabelElseItsNumber() {
        var strip = new CommandVoiceMeeterBasic(Voicemeeter.ControlType.STRIP, 0, Voicemeeter.DialType.GAIN, null);
        assertEquals("Input 1", nameOf(strip));

        when(voicemeeter.labelOf(Voicemeeter.ControlType.STRIP, 0)).thenReturn("Music");
        assertEquals("Music", nameOf(strip));
        assertEquals("Strip[0].Gain", nameOf(new CommandVoiceMeeterAdvanced("Strip[0].Gain", null, null)));
    }

    @ParameterizedTest
    @CsvSource({ "http://wled.local/json,wled.local", "https://me:pw@host:8080/a?b=c,host", "wled.local/json,wled.local", "'',HTTP request" })
    void httpNamesTheHost(String url, String expected) {
        assertEquals(expected, nameOf(new CommandHttpRequest(url, "PUT", null, null, null, null, null, null, null, null, null, null)));
    }

    @Test
    void anActionThatNamesNoTargetIsNamedByItsType() {
        var source = new CommandObsSetSourceVolume("Mic", null);

        assertEquals("Brightness", nameOf(new CommandBrightness(null)));
        assertEquals("Stepped switch", nameOf(new CommandAnalogBands(List.of())));
        assertEquals("Mic", nameOf(new CommandBrightness(null), source), "an action with a target goes first");
        assertNull(ControlName.of(Commands.EMPTY, "serial", 0));
    }

    @Test
    void theSelectedDiscordMemberIsNamed() {
        FakeCdi.register(DiscordSelection.class, mock(DiscordSelection.class, i -> Optional.empty()));

        assertEquals(CommandDiscordSelectedUserVolume.NOBODY, nameOf(new CommandDiscordSelectedUserVolume(false, null)));
    }
}
