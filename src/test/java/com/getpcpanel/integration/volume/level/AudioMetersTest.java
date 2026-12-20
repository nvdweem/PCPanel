package com.getpcpanel.integration.volume.level;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.feedback.FeedbackOutputs;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.LightState;
import com.getpcpanel.integration.volume.command.CommandVolumeFocus;
import com.getpcpanel.integration.volume.platform.AudioLevelMeter;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.sleepdetection.PanelsDarkEvent;

class AudioMetersTest {
    private static final int METER = 3;
    private static final int FADER = 6;
    private static final Commands FADER_ACTIONS = new Commands(List.of(new CommandVolumeFocus(null)), null);

    private FakeDevice device;
    private Map<Integer, OutputSetting> settings;
    /** What each (actions, source) pair peaks at. */
    private Map<String, Float> peaks;
    private AudioMeters sut;

    @BeforeEach
    void setUp() {
        device = new FakeDevice();
        settings = new HashMap<>();
        peaks = new HashMap<>();
        sut = new AudioMeters() {
            @Override protected List<FeedbackOutputs> outputDevices() { return List.of(device); }
            @Override protected Commands dialActions(String serial, int index) { return index == FADER ? FADER_ACTIONS : Commands.EMPTY; }
            @Nullable @Override protected OutputSetting setting(String serial, int index) { return settings.get(index); }
            @Override protected float peak(Commands commands, @Nullable String source, AudioLevelMeter.Levels levels) {
                return peaks.getOrDefault((commands == FADER_ACTIONS ? "fader" : "none") + "|" + source, 0f);
            }
        };
    }

    @Test
    void aMeterShowsWhatItsControlDrives() {
        peaks.put("fader|null", 1f);

        sut.show(AudioLevelMeter.Levels.NONE);

        assertEquals(List.of(255), device.shown);
    }

    @Test
    void aMeterWithASourceOfItsOwnShowsThatSource() {
        var setting = new OutputSetting();
        setting.setAudioSource("app:spotify");
        settings.put(METER, setting);
        peaks.put("fader|null", 1f);
        peaks.put("fader|app:spotify", 0.0316228f); // -30 dB: the source wins over what the fader drives

        sut.show(AudioLevelMeter.Levels.NONE);

        assertEquals(List.of(128), device.shown);
    }

    @Test
    void aMeterFallsBackGraduallyAfterSound() {
        peaks.put("fader|null", 1f);
        sut.show(AudioLevelMeter.Levels.NONE);
        peaks.clear();

        sut.show(AudioLevelMeter.Levels.NONE);

        assertTrue(device.shown.getLast() > 0 && device.shown.getLast() < 255, device.shown.toString());
    }

    @Test
    void aMeterShowingAValueIsLeftToFeedback() {
        var setting = new OutputSetting();
        setting.setLevel(OutputSetting.LevelSource.value);
        setting.setLevelValue("{{ 50 }}");
        settings.put(METER, setting);
        peaks.put("fader|null", 1f);

        sut.show(AudioLevelMeter.Levels.NONE);

        assertEquals(List.of(), device.shown);
        assertEquals(false, sut.wanted(), "nothing to measure for it");
    }

    @Test
    void wantsToMeasureOnlyWhileADeviceHasAMeter() {
        assertTrue(sut.wanted());

        device.meter = false;

        assertEquals(false, sut.wanted());
    }

    @Test
    void darkPanelsShowNoLevel() {
        peaks.put("fader|null", 1f);
        sut.onPanelsDark(new PanelsDarkEvent(true, true));

        sut.show(AudioLevelMeter.Levels.NONE);

        assertEquals(false, sut.wanted());
        assertEquals(List.of(0), device.shown);
    }

    private static final class FakeDevice implements FeedbackOutputs {
        boolean meter = true;
        final List<Integer> shown = new ArrayList<>();

        @Override public String serial() { return "xt"; }

        @Override
        public List<Output> outputs() {
            var list = new ArrayList<Output>();
            list.add(new Output(FADER, "fader", ControlKind.fader, Kind.level));
            if (meter) {
                list.add(new Output(METER, "meter", ControlKind.meter, Kind.meter));
            }
            return list;
        }

        @Override public int followedIndex(int index) { return index == METER ? FADER : -1; }
        @Override public void showMeter(int index, int value) { shown.add(value); }
        @Override public void writeLevel(int index, int value) { }
        @Override public void writeLight(int index, LightState state) { }
        @Override public void writeText(int index, String text) { }
        @Override public void blank() { }
    }
}
