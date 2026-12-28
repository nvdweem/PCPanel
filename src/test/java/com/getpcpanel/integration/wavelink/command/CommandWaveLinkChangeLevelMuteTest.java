package com.getpcpanel.integration.wavelink.command;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import com.getpcpanel.commands.DialValue;
import com.getpcpanel.commands.command.DialAction.DialActionParameters;
import com.getpcpanel.commands.curve.Curve;
import com.getpcpanel.integration.testutil.FakeCdi;
import com.getpcpanel.integration.wavelink.WaveLinkService;

@ResourceLock("cdi")
class CommandWaveLinkChangeLevelMuteTest {
    private WaveLinkService service;

    @BeforeEach
    void setUp() {
        service = mock(WaveLinkService.class);
        when(service.isReady()).thenReturn(true);
        FakeCdi.register(WaveLinkService.class, service);
    }

    @AfterEach
    void tearDown() {
        FakeCdi.clear();
    }

    private static void turn(WaveLinkCommandTarget target, String id2, boolean unmute, boolean atZero, int raw) {
        new CommandWaveLinkChangeLevel(target, "music", id2, unmute, atZero, null)
                .execute(new DialActionParameters("panel", false, new DialValue(null, Curve.LINEAR, raw)));
    }

    @Test
    void theMuteGoesAlongWithTheLevel() {
        turn(WaveLinkCommandTarget.Channel, null, true, true, 0);
        verify(service).setChannel("music", 0d, true);
        turn(WaveLinkCommandTarget.Channel, null, true, true, 255);
        verify(service).setChannel("music", 1d, false);
    }

    @Test
    void aChannelInOneMixIsMutedThere() {
        turn(WaveLinkCommandTarget.Mix, "stream", true, true, 0);
        verify(service).setChannel("music", "stream", 0d, true);
    }

    @Test
    void leftAloneTheMuteIsNotSent() {
        turn(WaveLinkCommandTarget.Channel, null, false, false, 0);
        verify(service).setChannel("music", 0d, null);
    }

    @Test
    void takesOverFromZeroWhenItUnmutes() {
        assertTrue(new CommandWaveLinkChangeLevel(WaveLinkCommandTarget.Channel, "music", null, false, true, null).unmutesOnChange());
        assertFalse(new CommandWaveLinkChangeLevel(WaveLinkCommandTarget.Channel, "music", null, null).unmutesOnChange());
    }
}
