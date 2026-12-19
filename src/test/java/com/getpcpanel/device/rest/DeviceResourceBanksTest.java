package com.getpcpanel.device.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.rest.model.dto.ControlAssignmentsUpdateDto;

import jakarta.enterprise.event.Event;

class DeviceResourceBanksTest {
    private DeviceResource sut;
    private Profile profile;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        var save = new Save();
        var ds = new DeviceSave(save, "midi", () -> LightingConfig.createAllColor("#000000"));
        profile = ds.getProfiles().getFirst();
        save.getDevices().put("s", ds);
        sut = new DeviceResource();
        sut.saveService = mock(SaveService.class);
        when(sut.saveService.get()).thenReturn(save);
        sut.eventBus = mock(Event.class);
    }

    private ControlAssignmentsUpdateDto banks(ControlBanks banks) {
        return new ControlAssignmentsUpdateDto(null, null, null, null, null, null, banks);
    }

    @Test
    void banksAreStoredForTheControl() {
        var banks = new ControlBanks("Game", List.of(new Bank("chat", "Chat", Commands.EMPTY, null)));

        sut.setControlAssignments("s", profile.getName(), 4, banks(banks));

        assertEquals("Chat", profile.getBanks().get(4).getBanks().getFirst().getName());
    }

    @Test
    void noBanksRemovesThem() {
        profile.getBanks().put(4, new ControlBanks("Game", List.of(new Bank("chat", "Chat", Commands.EMPTY, null))));

        sut.setControlAssignments("s", profile.getName(), 4, banks(new ControlBanks(null, List.of())));

        assertFalse(profile.getBanks().containsKey(4));
    }

    @Test
    void savingBanksTellsTheUi() {
        var banks = new ControlBanks("Game", List.of());
        sut.setControlAssignments("s", profile.getName(), 4, banks(banks));

        org.mockito.Mockito.verify(sut.eventBus).fire(new com.getpcpanel.rest.EventBroadcaster.BanksChangedEvent("s", profile.getName(), 4, banks));
    }

    @Test
    void aNamedFirstBankIsKeptWithoutFurtherBanks() {
        sut.setControlAssignments("s", profile.getName(), 4, banks(new ControlBanks("Game", List.of())));

        assertEquals("Game", profile.getBanks().get(4).getFirstName());
    }

    @Test
    void otherFieldsLeaveTheBanksAlone() {
        profile.getBanks().put(4, new ControlBanks("Game", List.of(new Bank("chat", "Chat", Commands.EMPTY, null))));

        sut.setControlAssignments("s", profile.getName(), 4, new ControlAssignmentsUpdateDto(Commands.EMPTY, null, null, null, null, null, null));

        assertTrue(profile.getBanks().containsKey(4));
    }
}
