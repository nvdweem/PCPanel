package com.getpcpanel.integration.media;

import java.util.List;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

/** Where players can't be read (macOS): no sessions, so media buttons light while held only. */
@DefaultBean
@ApplicationScoped
class NoMediaPlayback implements MediaPlayback {
    @Override
    public List<Session> sessions() {
        return List.of();
    }
}
