package com.getpcpanel.device.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.rest.model.dto.DeviceSnapshotDto;

import jakarta.enterprise.event.Event;

/** A saved device that isn't connected can still be looked at and edited. */
class DeviceResourceOfflineTest {
    private DeviceResource sut;
    private DeviceSave deviceSave;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        var save = new Save();
        deviceSave = new DeviceSave(save, "pcpanel", () -> LightingConfig.createAllColor("#000000"));
        deviceSave.setDisplayName("Desk");
        deviceSave.setCapabilities(DescriptorFactory.forType(DeviceType.PCPANEL_PRO));
        save.getDevices().put("s", deviceSave);
        sut = new DeviceResource();
        sut.saveService = mock(SaveService.class);
        when(sut.saveService.get()).thenReturn(save);
        sut.eventBus = mock(Event.class);
        sut.deviceHolder = mock(DeviceHolder.class);
        when(sut.deviceHolder.getDevice("s")).thenReturn(Optional.empty());
        sut.brightnessService = mock(com.getpcpanel.integration.device.BrightnessService.class);
    }

    @Test
    void anOfflineDeviceHasASnapshotFromItsSave() {
        var snapshot = DeviceSnapshotDto.offline("s", deviceSave);

        assertFalse(snapshot.connected());
        assertEquals("Desk", snapshot.displayName());
        assertEquals(deviceSave.getCurrentProfileName(), snapshot.currentProfile());
        assertEquals(deviceSave.getCapabilities(), snapshot.descriptor());
        assertEquals(snapshot.analogCount(), snapshot.analogValues().size());
        org.junit.jupiter.api.Assertions.assertTrue(snapshot.analogValues().stream().allMatch(v -> v == 0));
    }

    @Test
    void anOfflineDeviceCanBeRenamed() {
        sut.renameDevice("s", "Studio");

        assertEquals("Studio", deviceSave.getDisplayName());
    }

    @Test
    void anOfflineDevicesLightingCanBeEdited() {
        var lighting = LightingConfig.createAllColor("#ff0000");

        sut.setLighting("s", lighting);

        assertEquals("#ff0000", deviceSave.getProfile(deviceSave.getCurrentProfileName()).orElseThrow().lightingConfig().allColor());
    }

    @Test
    void anOfflineDeviceCanBeForgotten() {
        assertEquals(204, sut.removeDevice("s").getStatus());

        assertEquals(null, sut.saveService.get().getDeviceSave("s"));
    }

    @Test
    void theOrderHoldsEachKnownDeviceOnce() {
        var save = sut.saveService.get();
        save.getDevices().put("t", new DeviceSave(save, "pcpanel", () -> LightingConfig.createAllColor("#000000")));

        sut.reorderDevices(java.util.List.of("t", "gone", "s", "t"));

        assertEquals(java.util.List.of("t", "s"), save.getDeviceOrder());
    }

    @Test
    void aConnectedDeviceCannotBeForgotten() {
        when(sut.deviceHolder.getDevice("s")).thenReturn(Optional.of(mock(com.getpcpanel.device.Device.class)));

        assertEquals(409, sut.removeDevice("s").getStatus());
    }
}
