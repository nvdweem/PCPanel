package com.getpcpanel.integration.volume.platform.windows;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.function.IntFunction;

import javax.annotation.Nullable;

import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.event.Event;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonIgnore;

import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.AudioSession;

import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

@Getter
@EqualsAndHashCode(callSuper = true)
@RegisterForReflection // written as JSON
class WindowsAudioSession extends AudioSession {
    @JsonIgnore @ToString.Exclude private final AudioDevice device;
    /**
     * The handles Windows has for this session. Only for {@link WindowsAudioDevice}, under its lock; left out of the
     * equality because sessions are hashed and compared on any thread, without that lock.
     */
    @JsonIgnore @ToString.Exclude @EqualsAndHashCode.Exclude private final Set<Long> pointers = new HashSet<>();
    @JsonIgnore @ToString.Exclude @EqualsAndHashCode.Exclude private final IntFunction<ProcessOrigin> origins;
    /** Read on first use: sessions are created on a thread of the Windows audio API, which must not wait. */
    @JsonIgnore @Getter(AccessLevel.NONE) @EqualsAndHashCode.Exclude @Nullable private volatile ProcessOrigin origin;

    public WindowsAudioSession(AudioDevice device, Event<Object> eventBus, int pid, File executable, String title, String icon,
            float volume, boolean muted) {
        this(device, eventBus, pid, executable, title, icon, volume, muted, ProcessOrigin::of);
    }

    WindowsAudioSession(AudioDevice device, Event<Object> eventBus, int pid, File executable, String title, String icon,
            float volume, boolean muted, IntFunction<ProcessOrigin> origins) {
        super(eventBus, pid, executable, title, icon, volume, muted);
        this.device = device;
        this.origins = origins;
    }

    private ProcessOrigin origin() {
        var known = origin;
        if (known == null) {
            known = isSystemSounds() ? ProcessOrigin.MAIN : origins.apply(pid());
            origin = known;
        }
        return known;
    }

    @Override
    public String role() {
        return origin().role();
    }

    /**
     * The app this session belongs to: for a WebView2 process the app it runs for ({@code ms-teams.exe}), so App
     * volume, focus volume, the app picker and the process roles treat it as part of that app; else its own executable.
     */
    @Override
    public File executable() {
        var host = origin().host();
        return host == null ? ownExecutable() : host;
    }

    /** The executable of the process that plays this session, {@code msedgewebview2.exe} for a WebView2 one. */
    @JsonIgnore
    public File ownExecutable() {
        return super.executable();
    }

    /**
     * A WebView2 session goes by its app's name ("Microsoft Teams", else {@code ms-teams.exe}): the name
     * {@code SndCtrl.dll} gives it describes {@code msedgewebview2.exe} ("Microsoft Edge WebView2"), which every WebView2
     * app shares.
     */
    @Override
    public String title() {
        var origin = origin();
        if (origin.host() == null) {
            return super.title();
        }
        return StringUtils.defaultIfBlank(origin.hostName(), origin.host().getName());
    }

    /** Also the app's executable, so an action naming either the app or {@code msedgewebview2.exe} reaches the session. */
    @Override
    protected Collection<String> matchKeys() {
        var host = origin().host();
        if (host == null) {
            return super.matchKeys();
        }
        var keys = new ArrayList<>(super.matchKeys());
        keys.add(host.getName());
        return keys;
    }

    /**
     * A session's volume, mute, name and icon changes are reported by {@code SndCtrl.dll} from the
     * threads the Windows audio API owns, and those callbacks may not block. Delivery goes through the
     * device's off-thread bus so no observer runs on one.
     */
    @Override
    public String deviceId() {
        return device.id();
    }

    @Override
    protected void publish(Object event) {
        if (device instanceof WindowsAudioDevice windows) {
            windows.publish(event);
        } else {
            super.publish(event);
        }
    }
}
