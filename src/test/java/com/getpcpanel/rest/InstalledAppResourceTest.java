package com.getpcpanel.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.program.apps.InstalledApp;
import com.getpcpanel.integration.program.apps.InstalledAppScanner;
import com.getpcpanel.platform.process.RunningApps;
import com.getpcpanel.rest.model.dto.InstalledAppDto;

class InstalledAppResourceTest {
    private int scans;
    private RunningApps running;
    private InstalledAppResource resource;

    @BeforeEach
    void setUp() {
        scans = 0;
        running = mock(RunningApps.class);
        InstalledAppScanner scanner = () -> {
            scans++;
            return List.of(
                    new InstalledApp("Zoom", "C:\\all\\Zoom.lnk", "Zoom.exe"),
                    new InstalledApp("Audacity", "C:\\user\\Audacity.lnk", "audacity.exe"),
                    new InstalledApp("Audacity", "C:\\all\\Audacity.lnk", "audacity.exe"));
        };
        resource = new InstalledAppResource(scanner, (w, h, file) -> null, running);
    }

    @Test
    void listsInstalledAppsSortedWithoutDuplicates() {
        assertEquals(List.of(
                new InstalledAppDto("Audacity", "C:\\user\\Audacity.lnk", "audacity.exe", "audacity.exe", null, false),
                new InstalledAppDto("Zoom", "C:\\all\\Zoom.lnk", "Zoom.exe", "Zoom.exe", null, false)),
                resource.listInstalled());
    }

    @Test
    void aSecondListReusesTheScan() {
        resource.listInstalled();
        resource.listInstalled();

        assertEquals(1, scans);
    }

    @Test
    void tellsWhichOfTheAppsRun() {
        when(running.isRunning("slack")).thenReturn(true);

        assertEquals(List.of("slack"), resource.running(List.of("teams-for-linux", "slack")));
        assertEquals(List.of(), resource.running(null));
    }
}
