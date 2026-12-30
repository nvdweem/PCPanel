package com.getpcpanel.integration.keyboard.platform.windows;

import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.getpcpanel.integration.keyboard.command.CommandMedia.VolumeButton;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.windows.SndCtrlWindows;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinUser;

/** A media action aimed at an app that hangs: a real window whose thread handles no messages. */
@EnabledOnOs(OS.WINDOWS)
class WindowsMediaKeyHungAppTest {
    @Test
    void doesNotWaitForAnAppThatHangs() throws Exception {
        var shown = new CountDownLatch(1);
        var done = new CountDownLatch(1);
        var app = new Thread(() -> {
            var window = User32.INSTANCE.CreateWindowEx(0, "STATIC", "Hung app", WinUser.WS_POPUP | WinUser.WS_VISIBLE,
                    0, 0, 10, 10, null, null, null, null);
            try {
                if (window != null) {
                    shown.countDown();
                }
                done.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                if (window != null) {
                    User32.INSTANCE.DestroyWindow(window);
                }
            }
        }, "hung-app");
        app.start();
        try {
            assertTrue(shown.await(10, TimeUnit.SECONDS), "no window could be made");
            var keyboard = new WindowsKeyboard();
            keyboard.appCommandTimeoutMs = 50;
            keyboard.sndCtrl = mock(SndCtrlWindows.class);
            var self = (int) ProcessHandle.current().pid();
            when(keyboard.sndCtrl.getRunningApplications()).thenReturn(List.of(new ISndCtrl.RunningApplication(self, new File("hung.exe"), "Hung app")));

            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> keyboard.sendMediaKey(VolumeButton.playPause, List.of("hung.exe")));
        } finally {
            done.countDown();
            app.join(5_000);
        }
    }
}
