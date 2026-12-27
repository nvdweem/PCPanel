package com.getpcpanel.integration.media;

import java.util.List;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Reserve;

/** Where players can't be read (macOS): no sessions, so media buttons light while held only. */
@Reserve
@Priority(0)
@ApplicationScoped
class NoMediaPlayback implements MediaPlayback {
    @Override
    public List<Session> sessions() {
        return List.of();
    }
}
