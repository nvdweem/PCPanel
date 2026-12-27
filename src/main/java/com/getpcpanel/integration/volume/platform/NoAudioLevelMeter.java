package com.getpcpanel.integration.volume.platform;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Reserve;

/** The meter where none is implemented: audio-level lights show their loud color. */
@Reserve
@Priority(0)
@ApplicationScoped
class NoAudioLevelMeter implements AudioLevelMeter {
    @Override
    public boolean supported() {
        return false;
    }

    @Override
    public Levels sample() {
        return Levels.NONE;
    }
}
