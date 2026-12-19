package com.getpcpanel.integration.sonar.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import com.getpcpanel.integration.sonar.SonarMixSelection;
import com.getpcpanel.integration.sonar.SonarService;
import com.getpcpanel.integration.testutil.FakeCdi;

import re.walk.sonar.model.SonarChannel;
import re.walk.sonar.model.SonarMix;

@ResourceLock("cdi")
class CommandSonarVolumeLevelTest {
    private FakeSonarService sonar;

    @BeforeEach
    void setUp() {
        sonar = new FakeSonarService();
        FakeCdi.register(SonarService.class, sonar);
    }

    @AfterEach
    void tearDown() {
        FakeCdi.clear();
    }

    @Test
    void readsTheMixLevel() {
        sonar.setLevels(Map.of(SonarMix.streaming, 0.4));

        assertEquals(0.4f, new CommandSonarVolume(SonarChannel.Game, SonarMixSelection.streaming, false, null).readLevel());
    }

    @Test
    void bothMixesReadTheFirst() {
        sonar.setLevels(Map.of(SonarMix.monitoring, 0.7, SonarMix.streaming, 0.2));

        assertEquals(0.7f, new CommandSonarVolume(SonarChannel.Game, SonarMixSelection.both, false, null).readLevel());
    }

    @Test
    void notReadyIsNull() {
        sonar.setReady(false);
        sonar.setLevels(Map.of(SonarMix.streaming, 0.4));

        assertNull(new CommandSonarVolume(SonarChannel.Game, SonarMixSelection.streaming, false, null).readLevel());
    }
}
