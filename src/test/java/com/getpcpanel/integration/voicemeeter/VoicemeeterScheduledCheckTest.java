package com.getpcpanel.integration.voicemeeter;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.concurrent.VirtualScheduler;

/** VoiceMeeter is a Windows program, so only there is it looked for every second. */
class VoicemeeterScheduledCheckTest {
    private Voicemeeter sut;

    @BeforeEach
    void setUp() {
        sut = new Voicemeeter(new VirtualScheduler());
        sut.save = mock(SaveService.class);
        when(sut.save.get()).thenReturn(new Save());
        sut.api = mock(VoicemeeterAPI.class);
    }

    @Test
    void elsewhereTheCheckTouchesNothing() {
        sut.windows = false;

        sut.checkParamsDirtyScheduled();

        verifyNoInteractions(sut.save, sut.api);
    }

    @Test
    void onWindowsItLooksWhetherVoicemeeterIsOn() {
        sut.windows = true;

        sut.checkParamsDirtyScheduled();

        verify(sut.save).get();
        verifyNoInteractions(sut.api);
    }
}
