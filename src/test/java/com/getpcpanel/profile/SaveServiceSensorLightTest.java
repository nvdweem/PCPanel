package com.getpcpanel.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.Json;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.profile.dto.SensorLightConfig;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig.SINGLE_KNOB_MODE;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig.SINGLE_SLIDER_LABEL_MODE;
import com.getpcpanel.template.TemplateSaveMigration;
import com.getpcpanel.util.io.FileUtil;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.json.JsonMapper;

/** A save holding a Sensor light opens in a version from before the Sensor mode, and reloads as a Sensor light here. */
class SaveServiceSensorLightTest {
    @TempDir Path tmp;

    /** A knob light as PCPanel 2.6.0 reads it: its modes, without {@code SENSOR}, and nothing that ignores an unknown one. */
    @SuppressWarnings("unused")
    static class OldKnob {
        public OldMode mode;
        public String color1;
        public String color2;

        enum OldMode { NONE, STATIC, VOLUME_GRADIENT, AUDIO_LEVEL }
    }

    @Test
    void theFileSpellsASensorLightAsStaticWithItsSensorActive() throws Exception {
        var sut = saveService();
        sut.load();
        sut.get().createSaveForNewDevice("dev", DeviceType.PCPANEL_PRO);
        knob(sut).set(sensorLight());
        sut.save();

        var light = fileKnob();
        assertEquals("STATIC", light.path("mode").asString(""));
        assertTrue(light.at("/sensor/active").asBoolean(false));
        assertEquals("hwinfo:1:0:2", light.at("/sensor/sensor").asString(""));
    }

    @Test
    void anOlderVersionReadsTheFileAsAStaticLight() throws Exception {
        var sut = saveService();
        sut.load();
        sut.get().createSaveForNewDevice("dev", DeviceType.PCPANEL_PRO);
        knob(sut).set(sensorLight());
        sut.save();

        var old = JsonMapper.builderWithJackson2Defaults().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        var read = old.treeToValue(fileKnob(), OldKnob.class);
        assertEquals(OldKnob.OldMode.STATIC, read.mode);
        assertEquals("#123456", read.color1);
        // The spelling the API uses would fail the whole file in that version.
        assertThrows(InvalidFormatException.class, () -> old.readValue("{\"mode\":\"SENSOR\"}", OldKnob.class));
    }

    @Test
    void reloadingTheFileGivesTheSensorLightBack() throws Exception {
        var sut = saveService();
        sut.load();
        sut.get().createSaveForNewDevice("dev", DeviceType.PCPANEL_PRO);
        knob(sut).set(sensorLight());
        sut.save();

        var reloaded = saveService();
        reloaded.load();
        var light = knob(reloaded);
        assertEquals(SINGLE_KNOB_MODE.SENSOR, light.getMode());
        assertEquals("hwinfo:1:0:2", light.getSensor().getSensor());
        assertEquals(30.0, light.getSensor().getMin());
    }

    @Test
    void aSensorSliderLabelIsSpelledAndReloadedTheSameWay() throws Exception {
        var sut = saveService();
        sut.load();
        sut.get().createSaveForNewDevice("dev", DeviceType.PCPANEL_PRO);
        label(sut).set(new SingleSliderLabelLightingConfig().setMode(SINGLE_SLIDER_LABEL_MODE.SENSOR).setColor("#123456")
                                                            .setSensor(new SensorLightConfig().setSensor("cpu")));
        sut.save();

        var file = JsonMapper.builderWithJackson2Defaults().build().readTree(Files.readString(tmp.resolve("profiles.json")));
        var stored = file.at("/devices/dev/profiles/0/lightingConfig/sliderLabelConfigs/0");
        assertEquals("STATIC", stored.path("mode").asString(""));
        assertTrue(stored.at("/sensor/active").asBoolean(false));

        var reloaded = saveService();
        reloaded.load();
        assertEquals(SINGLE_SLIDER_LABEL_MODE.SENSOR, label(reloaded).getMode());
        assertEquals("cpu", label(reloaded).getSensor().getSensor());
    }

    @Test
    void aStaticLightKeepingSettingsFromAnEarlierSensorStaysStatic() throws Exception {
        var sut = saveService();
        sut.load();
        sut.get().createSaveForNewDevice("dev", DeviceType.PCPANEL_PRO);
        knob(sut).set(sensorLight().setMode(SINGLE_KNOB_MODE.STATIC));
        sut.save();

        assertFalse(fileKnob().at("/sensor/active").asBoolean(false));
        var reloaded = saveService();
        reloaded.load();
        assertEquals(SINGLE_KNOB_MODE.STATIC, knob(reloaded).getMode());
    }

    @Test
    void aLightModeFromANewerVersionReadsAsOff() throws Exception {
        var light = AppLikeMapper.build().readValue("{\"mode\":\"FROM_THE_FUTURE\",\"color1\":\"#FF0000\"}", SingleKnobLightingConfig.class);
        assertEquals(SINGLE_KNOB_MODE.NONE, light.getMode());
    }

    private static SingleKnobLightingConfig sensorLight() {
        return new SingleKnobLightingConfig().setMode(SINGLE_KNOB_MODE.SENSOR).setColor1("#123456")
                                             .setSensor(new SensorLightConfig().setSensor("hwinfo:1:0:2").setMin(30).setMax(80));
    }

    private static SingleKnobLightingConfig knob(SaveService sut) {
        return sut.get().getDeviceSave("dev").getProfiles().getFirst().lightingConfig().knobConfigs()[0];
    }

    private static SingleSliderLabelLightingConfig label(SaveService sut) {
        return sut.get().getDeviceSave("dev").getProfiles().getFirst().lightingConfig().sliderLabelConfigs()[0];
    }

    private JsonNode fileKnob() throws Exception {
        var file = JsonMapper.builderWithJackson2Defaults().build().readTree(Files.readString(tmp.resolve("profiles.json")));
        return file.at("/devices/dev/profiles/0/lightingConfig/knobConfigs/0");
    }

    private SaveService saveService() throws Exception {
        var fileUtil = new FileUtil();
        var root = FileUtil.class.getDeclaredField("rootPath");
        root.setAccessible(true);
        root.set(fileUtil, tmp.toString());
        var ensure = FileUtil.class.getDeclaredMethod("ensureRoot");
        ensure.setAccessible(true);
        ensure.invoke(fileUtil);

        var json = new Json();
        var mapper = Json.class.getDeclaredField("mapper");
        mapper.setAccessible(true);
        mapper.set(json, AppLikeMapper.build());

        var sut = new SaveService();
        sut.fileUtil = fileUtil;
        sut.json = json;
        sut.devices = new DeviceHolder();
        sut.templateMigration = new TemplateSaveMigration();
        sut.eventBus = new SaveServiceHistoryTest.NoEvents();
        sut.debouncer = new com.getpcpanel.util.concurrent.Debouncer();
        return sut;
    }
}
