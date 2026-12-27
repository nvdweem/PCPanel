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

    private float peak(String source) {
        return sources.peak(Commands.EMPTY, source, levels, List.of());
    }
}
