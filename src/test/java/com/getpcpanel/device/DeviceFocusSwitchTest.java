package com.getpcpanel.device;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.device.provider.pcpanel.OutputInterpreter;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.event.Event;

/** Switching profile by the app in front, with the names each platform gives. */
class DeviceFocusSwitchTest {
    private static final String GAME = "C:\\Games\\Game.exe";
    private static final String BROWSER = "C:\\Program Files\\Browser\\browser.exe";

    @Test
    void aPickedNameMatchesThePathOfTheAppInFront() {
        assertTrue(Device.isApp("Game.exe", GAME));
        assertTrue(Device.isApp("game", GAME));
        assertTrue(Device.isApp(GAME, "c:\\games\\game.EXE"));
        assertTrue(Device.isApp("Safari", "/Applications/Safari.app/Contents/MacOS/Safari"));
        assertTrue(Device.isApp("firefox", "firefox"));
    }

    @Test
    void anotherAppDoesNotMatch() {
        assertFalse(Device.isApp("Game.exe", "C:\\Games\\Game2.exe"));
        assertFalse(Device.isApp("D:\\Other\\Game.exe", GAME));
        assertFalse(Device.isApp("", GAME));
        assertFalse(Device.isApp("Game.exe", ""));
        assertFalse(Device.isApp("Game.exe", null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void switchesToTheProfileOfTheAppAndBack() {
        var descriptor = DescriptorFactory.forType(DeviceType.PCPANEL_PRO);
        var main = new Profile("main", DeviceType.PCPANEL_PRO);
        main.setMainProfile(true);
        var game = new Profile("game", DeviceType.PCPANEL_PRO);
        game.setActivateApplications(List.of("Game.exe"));
        game.setFocusBackOnLost(true);
        var save = new DeviceSave();
        save.getProfiles().clear();
        save.getProfiles().addAll(List.of(main, game));
        save.setCurrentProfile("main");
        var device = new GenericDevice(mock(SaveService.class), mock(OutputInterpreter.class), null, mock(Event.class), "serial", save, descriptor);

        device.focusChanged(BROWSER, GAME);
        assertSame(game, device.currentProfile());
        device.focusChanged(GAME, GAME); // another window of the game
        assertSame(game, device.currentProfile());
        device.focusChanged(GAME, BROWSER);
        assertSame(main, device.currentProfile());
    }
}
