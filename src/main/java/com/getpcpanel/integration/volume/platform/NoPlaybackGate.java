package com.getpcpanel.integration.volume.platform;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Reserve;

/** Where playback can't be seen: nothing plays. */
@Reserve
@Priority(0)
@ApplicationScoped
class NoPlaybackGate implements PlaybackGate {
    @Override
    public Playing check() {
        return Playing.NOTHING;
    }
}
