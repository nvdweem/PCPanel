package com.getpcpanel.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    private Device device;
    private Profile discord;
    private final List<Object> fired = new ArrayList<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        fired.clear();
        discord = profile("Discord");
        discord.getBanks().put(3, new ControlBanks("Game", new ArrayList<>(List.of(new Bank("chat", "Chat", Commands.EMPTY, null),
                new Bank("music", "Music", Commands.EMPTY, null)))));
        discord.setBankOrder(new ArrayList<>(List.of("Game", "Chat", "Music")));
        device = mock(Device.class);
        when(device.currentProfile()).thenReturn(discord);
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

    private static Profile profile(String name) {
        var profile = new Profile();
        profile.setName(name);
        return profile;
    }

    @Test
    void stepsThroughTheProfilesBanksAndBack() {
        assertEquals("Chat", switcher.select(SERIAL, BankSwitcher.NEXT));
        assertEquals("Music", switcher.select(SERIAL, BankSwitcher.NEXT));
        assertEquals("Game", switcher.select(SERIAL, BankSwitcher.NEXT));
        assertEquals("Music", switcher.select(SERIAL, BankSwitcher.PREVIOUS));
    }

    @Test
    void selectsABankByName() {
        assertEquals("Music", switcher.select(SERIAL, "music"));
        assertEquals(new BankChangedEvent(SERIAL, "Discord", "Music"), fired.getLast());
        assertEquals("Game", switcher.select(SERIAL, BankSwitcher.FIRST));
    }

    @Test
    void anUnknownBankChangesNothing() {
        switcher.select(SERIAL, "Music");

        assertNull(switcher.select(SERIAL, "Alice"));
        assertEquals("Music", switcher.baseLayer.activeBankName(SERIAL, discord));
    }

    @Test
    void reportsWhetherABankIsActive() {
        switcher.select(SERIAL, "Chat");

        assertTrue(switcher.isActive(SERIAL, "Chat"));
        assertEquals(false, switcher.isActive(SERIAL, "Music"));
        assertEquals(false, switcher.isActive(SERIAL, BankSwitcher.FIRST));
        assertNull(switcher.isActive(SERIAL, BankSwitcher.NEXT));
    }

    @Test
    void aProfileWithoutBanksDoesNothing() {
        when(device.currentProfile()).thenReturn(profile("Plain"));

        assertNull(switcher.select(SERIAL, BankSwitcher.NEXT));
        assertNull(switcher.isActive(SERIAL, "Game"));
        assertTrue(fired.isEmpty());
    }

    @Test
    void aProfileRemembersItsBankWhileAnotherRuns() {
        switcher.select(SERIAL, "Music");
        var music = profile("Music");
        music.getBanks().put(0, new ControlBanks("Normal", new ArrayList<>(List.of(new Bank("x", "Loud", Commands.EMPTY, null)))));
        when(device.currentProfile()).thenReturn(music);

        assertEquals("Normal", switcher.baseLayer.activeBankName(SERIAL, music));
        assertEquals("Loud", switcher.select(SERIAL, BankSwitcher.NEXT));
        when(device.currentProfile()).thenReturn(discord);

        assertEquals("Music", switcher.baseLayer.activeBankName(SERIAL, discord));
        assertFalse(switcher.isActive(SERIAL, "Game"));
    }

    @Test
    void aBankIsChosenByExactlyItsName() {
        assertTrue(switcher.selectNamed(SERIAL, "Music"));
        assertTrue(switcher.isActive(SERIAL, "Music"));
        assertEquals(1, fired.size());

        assertFalse(switcher.selectNamed(SERIAL, "next"), "a step is no name");
        assertFalse(switcher.selectNamed(SERIAL, "Nope"));
        assertTrue(switcher.isActive(SERIAL, "Music"));
    }
}
