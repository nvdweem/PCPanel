package com.getpcpanel.integration.volume.platform.windows;

import java.io.File;
import java.util.HashSet;
import java.util.Set;
import java.util.function.IntFunction;

import javax.annotation.Nullable;

import jakarta.enterprise.event.Event;

import com.fasterxml.jackson.annotation.JsonIgnore;

import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.AudioSession;

import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

@Getter
@EqualsAndHashCode(callSuper = true)
class WindowsAudioSession extends AudioSession {
    @JsonIgnore @ToString.Exclude private final AudioDevice device;
    @JsonIgnore private final Set<Long> pointers = new HashSet<>();
    @JsonIgnore @ToString.Exclude @EqualsAndHashCode.Exclude private final IntFunction<String> roles;
    /** Read on first use: sessions are created on a thread of the Windows audio API, which must not wait. */
    @JsonIgnore @Getter(AccessLevel.NONE) @EqualsAndHashCode.Exclude @Nullable private volatile String role;

    public WindowsAudioSession(AudioDevice device, Event<Object> eventBus, int pid, File executable, String title, String icon,
            float volume, boolean muted) {
        this(device, eventBus, pid, executable, title, icon, volume, muted, ProcessRoles::of);
    }

    WindowsAudioSession(AudioDevice device, Event<Object> eventBus, int pid, File executable, String title, String icon,
            float volume, boolean muted, IntFunction<String> roles) {
        super(eventBus, pid, executable, title, icon, volume, muted);
        this.device = device;
        this.roles = roles;
    }

    @Override
    public String role() {
        var known = role;
        if (known == null) {
            known = isSystemSounds() ? ProcessRoles.MAIN : roles.apply(pid());
            role = known;
        }
        return known;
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
