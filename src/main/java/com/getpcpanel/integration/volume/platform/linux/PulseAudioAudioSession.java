package com.getpcpanel.integration.volume.platform.linux;

import java.io.File;
import java.util.Collection;

import javax.annotation.Nullable;

import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.event.Event;

import com.getpcpanel.integration.volume.platform.AudioSession;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import one.util.streamex.StreamEx;

@Getter
@EqualsAndHashCode(callSuper = true)
@RegisterForReflection // written as JSON
class PulseAudioAudioSession extends AudioSession {
    private final int index;

    /**
     * The stream's {@code pipewire.access.portal.app_id} (e.g. {@code com.spotify.Client}) when present.
     * Used as an extra match key so Flatpak apps - whose sink-input may carry no process metadata at all -
     * can still be targeted by binding to their app id (see #88, #92).
     */
    @EqualsAndHashCode.Exclude @Nullable private final String portalAppId;

    /** The output this stream plays on (its sink's name), when known. */
    @EqualsAndHashCode.Exclude @Nullable private final String sinkId;

    /** Paused: the app holds the stream but sends nothing (PulseAudio's "Corked"). */
    @EqualsAndHashCode.Exclude private boolean corked;

    /** The stream's index: an app can have several streams, and one can move to another output. */
    @Override
    public Object key() {
        return index;
    }

    public PulseAudioAudioSession(Event<Object> eventBus, int index, int pid, File executable, String title, String icon, float volume, boolean muted, @Nullable String portalAppId) {
        this(eventBus, index, pid, executable, title, icon, volume, muted, portalAppId, null);
    }

    public PulseAudioAudioSession(Event<Object> eventBus, int index, int pid, File executable, String title, String icon, float volume, boolean muted, @Nullable String portalAppId,
            @Nullable String sinkId) {
        super(eventBus, pid, executable, title, icon, volume, muted);
        this.index = index;
        this.portalAppId = portalAppId;
        this.sinkId = sinkId;
    }

    PulseAudioAudioSession corked(boolean corked) {
        this.corked = corked;
        return this;
    }

    @Override
    @Nullable
    public String deviceId() {
        return sinkId;
    }

    @Override
    protected AudioSession setVolumeNoTrigger(float volume) {
        return super.setVolumeNoTrigger(volume);
    }

    /**
     * A PulseAudio stream is additionally addressable by its portal app id, which for a sandboxed app may be the
     * only identifier it exposes.
     */
    @Override
    protected Collection<String> matchKeys() {
        return StreamEx.of(super.matchKeys()).append(portalAppId).toList();
    }

    /** A stream plays while it is not paused (corked). */
    @Override
    public boolean playing() {
        return !corked;
    }
}
