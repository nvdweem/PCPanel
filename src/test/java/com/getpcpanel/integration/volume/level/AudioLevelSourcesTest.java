package com.getpcpanel.integration.volume.level;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.volume.command.CommandVolumeFocus;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.platform.AudioLevelMeter;
import com.getpcpanel.integration.volume.platform.ISndCtrl;

@DisplayName("AudioLevelSources")
class AudioLevelSourcesTest {
    private final AudioLevelMeter.Levels levels = new AudioLevelMeter.Snapshot(Map.of(), Map.of("mic", 0.4f, "speakers", 0.7f), 0.7f);
    private AudioLevelSources sources;

    @BeforeEach
    void setUp() {
        sources = new AudioLevelSources();
        sources.sndCtrl = mock(ISndCtrl.class);
    }

    @Test
    @DisplayName("the default output and microphone are sources of their own")
    void defaults() {
        when(sources.sndCtrl.defaultDeviceOnEmpty(ISndCtrl.DEFAULT_INPUT)).thenReturn("mic");
        assertEquals(0.7f, peak("defaultOutput"));
        assertEquals(0.4f, peak("defaultInput"));
    }

    @Test
    @DisplayName("without a microphone the default microphone is silent")
    void noMicrophone() {
        assertEquals(0f, peak("defaultInput"));
    }

    @Test
    @DisplayName("a platform without sessions gives the levels of apps by name")
    void appsByName() {
        var apps = mock(AudioLevelMeter.Apps.class);
        when(apps.named(List.of("Music"))).thenReturn(0.3f);
        when(apps.focused()).thenReturn(0.2f);
        var byName = mock(AudioLevelMeter.Levels.class);
        when(byName.apps()).thenReturn(apps);
        when(byName.defaultOutput()).thenReturn(0.9f);

        assertEquals(0.3f, sources.peak(Commands.EMPTY, "app:Music", byName, List.of()));
        var dial = DialCommandParams.DEFAULT;
        assertEquals(0.3f, sources.peak(new Commands(List.of(new CommandVolumeProcess(List.of("Music"), null, false, false, dial)), CommandsType.allAtOnce), null, byName, List.of()));
        assertEquals(0.2f, sources.peak(new Commands(List.of(new CommandVolumeFocus(false, false, dial)), CommandsType.allAtOnce), null, byName, List.of()));
    }

    private float peak(String source) {
        return sources.peak(Commands.EMPTY, source, levels, List.of());
    }
}
