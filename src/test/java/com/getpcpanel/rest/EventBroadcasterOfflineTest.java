package com.getpcpanel.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.Device;
import com.getpcpanel.profile.BankChangedEvent;
import com.getpcpanel.profile.BankService;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.LightingConfig;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** The UI lists saved devices that aren't connected; the broadcaster keeps that list in step with the save. */
class EventBroadcasterOfflineTest {
    private final List<String> sent = new ArrayList<>();
    private EventBroadcaster sut;
    private Save save;

    @BeforeEach
    void setUp() {
        sent.clear();
        save = new Save();
        save.getDevices().put("desk", device("Desk"));
        sut = new EventBroadcaster();
        sut.objectMapper = JsonMapper.builderWithJackson2Defaults().build();
        sut.saveService = mock(SaveService.class);
        when(sut.saveService.get()).thenAnswer(i -> save);
        sut.deviceHolder = mock(DeviceHolder.class);
        when(sut.deviceHolder.getDevice(org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
        sut.broadcastQueue = new WebSocketBroadcastQueue(sent::add) {
            @Override
            void enqueue(String json) {
                sent.add(json);
            }
        };
    }

    private DeviceSave device(String name) {
        var ds = new DeviceSave(save, "pcpanel", () -> LightingConfig.createAllColor("#000000"));
        ds.setDisplayName(name);
        ds.setCapabilities(DescriptorFactory.forType(DeviceType.PCPANEL_PRO));
        return ds;
    }

    @Test
    void theLevelsARingShowsReachTheUi() {
        sut.onOutputLevels(new com.getpcpanel.device.feedback.OutputLevelsChangedEvent("desk", java.util.Map.of(3, 128)));

        assertTrue(sent.getFirst().contains("\"output_levels\"") && sent.getFirst().contains("\"3\":128"), sent.toString());
    }

    @Test
    void whatADisplayShowsReachesTheUi() {
        sut.onOutputLevels(new com.getpcpanel.device.feedback.OutputLevelsChangedEvent("desk", java.util.Map.of(), java.util.Map.of(),
                java.util.Map.of(5, new com.getpcpanel.device.feedback.ShownText(List.of("Discord"), List.of())),
                java.util.Map.of(6, new com.getpcpanel.device.feedback.ControlFace("volume-x", null))));

        assertTrue(sent.getFirst().contains("\"5\":{\"lines\":[\"Discord\"]"), sent.toString());
        assertTrue(sent.getFirst().contains("\"faces\":{\"6\":{\"icon\":\"volume-x\""), sent.toString());
    }

    /** A rename tells of the bank renamed, which need not be the one the device runs. */
    @Test
    void theUiHearsWhichBankTheCurrentProfileRuns() {
        var profile = save.getDevices().get("desk").getProfiles().getFirst();
        profile.getBanks().put(1, new ControlBanks("Game", List.of(new Bank("b2", "Chat", null, null))));
        var device = mock(Device.class);
        when(device.currentProfile()).thenReturn(profile);
        when(sut.deviceHolder.getDevice("desk")).thenReturn(Optional.of(device));
        var banks = new BankService();
        sut.baseLayer = mock(BaseLayerService.class);
        when(sut.baseLayer.activeBankName("desk", profile)).thenAnswer(i -> banks.active("desk", profile.getName()));
        banks.setActive("desk", profile.getName(), "Chat");

        sut.onBankChanged(new BankChangedEvent("desk", profile.getName(), "Game"));

        assertTrue(sent.getFirst().contains("\"bank_changed\"") && sent.getFirst().contains("\"activeBank\":\"Chat\""), sent.toString());
    }

    @Test
    void aDeviceThatDisconnectsStaysListedAsOffline() {
        sut.onDeviceDisconnected(new DeviceScanner.DeviceDisconnectedEvent("desk"));

        assertTrue(sent.get(0).contains("\"device_disconnected\""), sent.toString());
        assertTrue(sent.get(1).contains("\"device_snapshot\"") && sent.get(1).contains("\"connected\":false"), sent.toString());
    }

    @Test
    void aSavedDeviceThatLeavesTheSaveIsRemoved() {
        sut.onSave(new SaveService.SaveEvent(save, false)); // announces "desk" as offline
        sent.clear();

        save.getDevices().remove("desk");
        sut.onSave(new SaveService.SaveEvent(save, false));

        assertEquals(1, sent.size(), sent.toString());
        assertTrue(sent.getFirst().contains("\"device_removed\"") && sent.getFirst().contains("\"desk\""), sent.toString());
    }

    @Test
    void theOrderOfTheDevicesIsToldWhenItChanges() {
        sut.onSave(new SaveService.SaveEvent(save, false)); // announces "desk" as offline
        sent.clear();

        save.setDeviceOrder(List.of("other", "desk"));
        sut.onSave(new SaveService.SaveEvent(save, false));
        sut.onSave(new SaveService.SaveEvent(save, false));

        assertEquals(1, sent.size(), sent.toString());
        assertTrue(sent.getFirst().contains("\"device_order\"") && sent.getFirst().contains("[\"other\",\"desk\"]"), sent.toString());
    }

    @Test
    void aRemovedDeviceIsNotAnnouncedAgainByItsDisconnect() {
        save.getDevices().remove("desk");

        sut.onDeviceDisconnected(new DeviceScanner.DeviceDisconnectedEvent("desk"));

        assertEquals(1, sent.size(), "only the disconnect: " + sent);
    }
}
