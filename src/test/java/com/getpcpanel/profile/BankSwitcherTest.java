package com.getpcpanel.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;

import jakarta.enterprise.event.Event;

class BankSwitcherTest {
    private static final String SERIAL = "dev";
    private BankSwitcher switcher;
    private final List<Object> fired = new ArrayList<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        fired.clear();
        var profile = new Profile();
        profile.setName("p");
        profile.getBanks().put(3, new ControlBanks("Game", List.of(new Bank("chat", "Chat", Commands.EMPTY, null),
                new Bank("music", "Music", Commands.EMPTY, null))));
        var device = mock(Device.class);
        when(device.currentProfile()).thenReturn(profile);
        switcher = new BankSwitcher();
        switcher.devices = new DeviceHolder() {
            @Override
            public Optional<Device> getDevice(String key) {
                return Optional.of(device);
            }
        };
        switcher.banks = new BankService();
        switcher.baseLayer = new BaseLayerService();
        switcher.baseLayer.banks = switcher.banks;
        switcher.eventBus = mock(Event.class);
        org.mockito.Mockito.doAnswer(i -> fired.add(i.getArgument(0))).when(switcher.eventBus).fire(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void aButtonWithoutBanksSwitchesTheDevicesOnlyBankedControl() {
        assertEquals(3, switcher.ownControl(SERIAL, 7));
        assertEquals(3, switcher.ownControl(SERIAL, 3));
    }

    @Test
    void stepsThroughTheBanksAndBack() {
        assertEquals("Chat", switcher.select(SERIAL, 3, BankSwitcher.NEXT));
        assertEquals("Music", switcher.select(SERIAL, 3, BankSwitcher.NEXT));
        assertEquals("Game", switcher.select(SERIAL, 3, BankSwitcher.NEXT));
        assertEquals("Music", switcher.select(SERIAL, 3, BankSwitcher.PREVIOUS));
    }

    @Test
    void selectsABankById() {
        assertEquals("Music", switcher.select(SERIAL, 3, "music"));
        assertEquals(new BankChangedEvent(SERIAL, 3, 2), fired.getLast());
        assertEquals("Game", switcher.select(SERIAL, 3, BankSwitcher.FIRST));
    }

    @Test
    void reportsWhetherABankIsActive() {
        switcher.select(SERIAL, 3, "chat");

        assertTrue(switcher.isActive(SERIAL, 3, "chat"));
        assertEquals(false, switcher.isActive(SERIAL, 3, "music"));
        assertNull(switcher.isActive(SERIAL, 3, BankSwitcher.NEXT));
    }

    @Test
    void aControlWithoutBanksDoesNothing() {
        assertNull(switcher.select(SERIAL, 0, BankSwitcher.NEXT));
        assertTrue(fired.isEmpty());
    }
}
