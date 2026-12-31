package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.getpcpanel.alerts.AlertService;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.integration.visualizer.VisualizerService;
import com.getpcpanel.integration.volume.overlay.ControlMap.State;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.SensorLightConfig;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig.SINGLE_SLIDER_MODE;
import com.getpcpanel.sensors.SensorService;
import com.getpcpanel.sensors.dto.Sensor;

class LightReasonTest {
    private final Device device = mock(Device.class);
    private final LightReason sut = new LightReason();

    @BeforeEach
    void setUp() {
        sut.alerts = mock(AlertService.class);
        sut.visualizer = mock(VisualizerService.class);
        sut.sensors = mock(SensorService.class);
        sut.baseLayer = mock(BaseLayerService.class);
        when(sut.alerts.showing(any(), any())).thenReturn(Optional.empty());
        when(sut.sensors.current()).thenReturn(Map.of("cpu", new Sensor("cpu", "CPU load", "System", "%", 100)));
        when(device.getSerialNumber()).thenReturn("s");
        when(device.descriptor()).thenReturn(DescriptorFactory.forType(DeviceType.PCPANEL_PRO));
        var lighting = LightingConfig.defaultLightingConfig(DeviceType.PCPANEL_PRO);
        lighting.setLightingMode(LightingMode.CUSTOM);
        var sensor = new SensorLightConfig();
        sensor.setSensor("cpu");
        lighting.sliderConfigs()[1] = new SingleSliderLightingConfig();
        lighting.sliderConfigs()[1].setMode(SINGLE_SLIDER_MODE.SENSOR);
        lighting.sliderConfigs()[1].setSensor(sensor);
        when(device.lightingConfig()).thenReturn(lighting);
        when(sut.baseLayer.effectiveLighting(any(), any())).thenReturn(lighting);
    }

    @Test
    void aSensorLightTellsItsReadingInItsColorNow() {
        assertEquals(new State("CPU load 100 %", "#FF0000"), sut.of(device, 6, false));
        assertNull(sut.of(device, 5, false));
    }

    @Test
    void whatShowsOverItComesFirst() {
        when(sut.alerts.showing("s", "slider:1")).thenReturn(Optional.of(NotificationAlert.muted("#AA0000", null, false, "id")));
        assertEquals(new State("Muted", "#AA0000"), sut.of(device, 6, false));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', quoteCharacter = '`', value = {
            "obs.streaming; OBS streaming",
            "!obs.streaming; Not OBS streaming",
            "sensor.reading.get('cpu').value > 60; CPU load 63 %",
            "ha.entity.get('light.desk').on; Light.desk on",
            "discord.someoneSpeaking && !muted; Discord someone speaking and not muted",
            "wl.target.muted; Muted",
            "profile == 'Gaming'; Profile Gaming",
            "audio.device.get('{0.0.0.00000000}.{5a6b}').muted; Sound muted",
            "{{#if a}}x{{/if}}; Own condition" })
    void saysAConditionInWords(String condition, String words) {
        assertEquals(words, LightReason.readable(condition, Map.of("cpu", new Sensor("cpu", "CPU load", "System", "%", 62.7))));
    }
}
