package com.getpcpanel.profile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationShow;

import lombok.Data;
import lombok.NoArgsConstructor;
import one.util.streamex.StreamEx;

@Data
@NoArgsConstructor
public class DeviceSave {
    private String displayName;
    private List<Profile> profiles = new ArrayList<>();
    private String currentProfileName;

    /**
     * Self-identifying persistence (Phase 2): the provider that owns this device, the provider's
     * device-kind id, and a snapshot of its capability descriptor. All nullable and default-absent
     * so legacy {@code profiles.json} entries (which carried none of these) deserialize unchanged;
     * back-filled at connect time from the live descriptor. {@code providerId} is migrated to
     * {@code "pcpanel"} on load for legacy files (it is the only provider they could have been).
     */
    @Nullable private String providerId;
    @Nullable private String deviceKindId;
    @Nullable private DeviceDescriptor capabilities;

    /**
     * Provider-specific connection parameters needed to reconnect a manually-added device on
     * startup (e.g. a Deej device's {@code port} and {@code baud}). Nullable and default-absent so
     * legacy saves and auto-discovered (PCPanel/HID) devices carry nothing extra.
     */
    @Nullable private Map<String, String> providerConfig;

    /**
     * The notifications of each control on every profile, by control ({@code knob:<n>}, {@code slider:<n>}, {@code logo} on a
     * PCPanel, {@code control:<index>} on a device drawn from a template), top first. A profile's own come above these
     * ({@link Profile#getNotifications()}).
     */
    @Nullable private Map<String, List<NotificationAlert>> notifications;
    /** How each control shows its notifications when more than one is active, by control; absent is the top one. */
    @Nullable private Map<String, NotificationShow> notificationShow;
    /**
     * Whether the notification lights of the settings ({@code Save.notificationAlerts}) were moved to this device's controls.
     * False only for a device saved before notifications were kept per control; a device saved since starts with them moved.
     */
    private boolean legacyAlertsMoved;

    /**
     * Builds a fresh save for a device described by {@code descriptor}. The display-name base is
     * derived from the provider so a PCPanel device still becomes {@code pcpanel1}, {@code pcpanel2},
     * ... exactly as before.
     */
    public DeviceSave(Save parent, DeviceDescriptor descriptor) {
        this(parent, descriptor.providerId(), () -> LightingConfig.defaultLightingConfig(descriptor));
        providerId = descriptor.providerId();
        deviceKindId = descriptor.deviceKindId();
        capabilities = descriptor;
    }

    /**
     * Builds a fresh save with an explicit display-name base and a default-lighting supplier,
     * decoupled from {@link DeviceType}.
     */
    public DeviceSave(Save parent, String displayNameBase, Supplier<LightingConfig> defaultLighting) {
        legacyAlertsMoved = true;
        var i = 1;
        while (true) {
            var name = displayNameBase + i;
            i++;
            if (!parent.doesDeviceDisplayNameExist(name)) {
                displayName = name;
                break;
            }
        }

        ensureCurrentProfile(defaultLighting);
    }

    /** @deprecated use {@link #DeviceSave(Save, DeviceDescriptor)}; kept as a shim during the device-layer transition. */
    @Deprecated
    public DeviceSave(Save parent, DeviceType dt) {
        this(parent, "pcpanel", () -> LightingConfig.defaultLightingConfig(dt));
    }

    public Optional<Profile> setCurrentProfile(String p) {
        var profile = getProfile(p);
        if (profile.isEmpty())
            return Optional.empty();
        currentProfileName = p;
        return profile;
    }

    public Optional<Profile> getProfile(@Nullable String name) {
        if (name == null) {
            return Optional.empty();
        }
        return StreamEx.of(profiles).findFirst(p -> p.getName().equals(name));
    }

    /**
     * The active profile, falling back to the first one when {@link #currentProfileName} names none.
     *
     * <p>The fallback also <em>adopts</em> that profile's name, so the pointer always names a profile
     * that exists. Everything the app itself does goes through this method and so works either way,
     * but the name is also what the UI is told the active profile is, and what it puts in the URL of
     * every assignment it saves — and those endpoints resolve the profile strictly. A pointer left
     * naming nothing therefore reads perfectly while every save 404s, for as long as the file says so
     * (issue #150).
     */
    @JsonIgnore
    private Optional<Profile> getCurrentProfile() {
        var p = getProfile(currentProfileName);
        if (!profiles.isEmpty() && p.isEmpty()) {
            var first = profiles.get(0);
            currentProfileName = first.getName();
            return Optional.of(first);
        }
        return p;
    }

    @SuppressWarnings("unused") // Used by Jackson when deserializing
    public void setCurrentProfileName(String currentProfileName) {
        this.currentProfileName = currentProfileName;
        setCurrentProfile(currentProfileName);
    }

    public Profile ensureCurrentProfile(Supplier<LightingConfig> defaultLighting) {
        return getCurrentProfile().orElseGet(() -> {
            var profile = new Profile("profile1", defaultLighting);
            profiles.add(profile);
            currentProfileName = profile.getName();
            return profile;
        });
    }

    /** The notifications of {@code control} on every profile, top first; empty when it has none. */
    public List<NotificationAlert> notificationsOf(String control) {
        var all = notifications;
        var list = all == null ? null : all.get(control);
        return list == null ? List.of() : list;
    }

    /** How {@code control} shows its notifications. */
    public NotificationShow notificationShowOf(String control) {
        var all = notificationShow;
        var show = all == null ? null : all.get(control);
        return show == null ? NotificationShow.DEFAULT : show;
    }

    /** @deprecated use {@link #ensureCurrentProfile(Supplier)}; kept as a shim during the device-layer transition. */
    @Deprecated
    public Profile ensureCurrentProfile(DeviceType dt) {
        return ensureCurrentProfile(() -> LightingConfig.defaultLightingConfig(dt));
    }
}
