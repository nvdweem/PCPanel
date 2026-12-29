package com.getpcpanel.profile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.integration.osc.dto.OSCBinding;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.OutputSetting;

import one.util.streamex.StreamEx;
import lombok.Data;
import tools.jackson.databind.annotation.JsonDeserialize;

@Data
public class Profile {
    private String name;
    @JsonProperty("isMainProfile") private boolean isMainProfile;
    /**
     * Marks this profile as the device's "base layer": a fallback consulted for any control the active
     * profile leaves unconfigured (no command) or unlit (per-control lighting NONE), mute-colors
     * included. At most one profile per device should carry this flag.
     */
    @JsonProperty("isBaseLayer") private boolean isBaseLayer;
    @JsonDeserialize(using = CommandMapDeserializer.class) private Map<Integer, Commands> buttonData = new HashMap<>();
    @JsonDeserialize(using = CommandMapDeserializer.class) private Map<Integer, Commands> dblButtonData = new HashMap<>();
    @JsonDeserialize(using = CommandMapDeserializer.class) private Map<Integer, Commands> releaseButtonData = new HashMap<>();
    @JsonDeserialize(using = CommandMapDeserializer.class) private Map<Integer, Commands> holdButtonData = new HashMap<>();
    @JsonDeserialize(using = CommandMapDeserializer.class) private Map<Integer, Commands> dialData = new HashMap<>();
    @JsonDeserialize(using = KnobSettingMapDeserializer.class) private Map<Integer, KnobSetting> knobSettings = new ConcurrentHashMap<>();
    private LightingConfig lightingConfig;
    private boolean focusBackOnLost;
    private List<String> activateApplications = new ArrayList<>();
    private String activationShortcut;
    private Map<Integer, OSCBinding> oscBinding = new HashMap<>(); // Button/dial to OSC binding
    /** What the outputs of a control show (a display's text, a light's condition), by control index; read by the feedback thread. */
    private Map<Integer, OutputSetting> outputData = new ConcurrentHashMap<>();
    /** A control's further banks of actions, by control index; read by the feedback thread. */
    private Map<Integer, ControlBanks> banks = new ConcurrentHashMap<>();
    /**
     * The names of the profile's banks in order, for next and previous bank and the order of every control's chips; a
     * control's first bank in this order is its own actions. Null in a save from before banks were shared by name.
     */
    @Nullable private List<String> bankOrder;
    /**
     * The conditions and notifications of each control on this profile only, by control as in
     * {@code DeviceSave.notifications}, top first; they come below the device's for every profile.
     */
    private Map<String, List<NotificationAlert>> notifications = new ConcurrentHashMap<>();

    /**
     * Whether the muted colors and light templates of this profile are in its controls' lists. False only for a profile
     * saved before conditions; see {@code ConditionMigration}.
     */
    private boolean conditionsMoved;

    /** Reads the property of this name; Jackson setting the field itself fails on an Intel Mac, see {@code FinalFieldPropertyTest}. */
    @JsonProperty("isMainProfile")
    private void readMainProfile(boolean mainProfile) {
        isMainProfile = mainProfile;
    }

    /** As {@link #readMainProfile}. */
    @JsonProperty("isBaseLayer")
    private void readBaseLayer(boolean baseLayer) {
        isBaseLayer = baseLayer;
    }

    /**
     * Builds a profile with its initial lighting from a supplier, decoupled from {@link DeviceType}.
     */
    public Profile(String name, Supplier<LightingConfig> defaultLighting) {
        this.name = name;
        lightingConfig = defaultLighting.get();
        conditionsMoved = true;
    }

    public void setOutputData(@Nullable Map<Integer, OutputSetting> outputData) {
        this.outputData = concurrentCopy(outputData);
    }

    public void setNotifications(@Nullable Map<String, List<NotificationAlert>> notifications) {
        var copy = new ConcurrentHashMap<String, List<NotificationAlert>>();
        if (notifications != null) {
            notifications.forEach((k, v) -> {
                if (k != null && v != null && !v.isEmpty()) {
                    copy.put(k, List.copyOf(v));
                }
            });
        }
        this.notifications = copy;
    }

    /** The notifications of {@code control} on this profile only, top first; empty when it has none. */
    public List<NotificationAlert> notificationsOf(String control) {
        var list = notifications.get(control);
        return list == null ? List.of() : list;
    }

    public void setBanks(@Nullable Map<Integer, ControlBanks> banks) {
        this.banks = concurrentCopy(banks);
    }

    private static <V> Map<Integer, V> concurrentCopy(@Nullable Map<Integer, V> source) {
        var copy = new ConcurrentHashMap<Integer, V>();
        if (source != null) {
            source.forEach((k, v) -> {
                if (k != null && v != null) {
                    copy.put(k, v);
                }
            });
        }
        return copy;
    }

    /** @deprecated use {@link #Profile(String, Supplier)}; kept as a shim during the device-layer transition. */
    @Deprecated
    public Profile(String name, DeviceType dt) {
        this(name, () -> LightingConfig.defaultLightingConfig(dt));
    }

    protected Profile() {
    }

    public LightingConfig lightingConfig() {
        return lightingConfig.deepCopy();
    }

    public void setLightingConfig(LightingConfig lightingConfig) {
        this.lightingConfig = lightingConfig.deepCopy();
    }

    public String toString() {
        return name;
    }

    /**
     * A control's settings, created on first use. The map is concurrent because that first use can come from the
     * input thread while a device snapshot is being serialized on another; a map read from the save file is
     * swapped for a concurrent copy before the first insert.
     */
    public KnobSetting getKnobSettings(int knob) {
        if (!(knobSettings instanceof ConcurrentHashMap)) {
            synchronized (this) {
                if (!(knobSettings instanceof ConcurrentHashMap)) {
                    knobSettings = new ConcurrentHashMap<>(knobSettings);
                }
            }
        }
        return knobSettings.computeIfAbsent(knob, k -> new KnobSetting());
    }

    public Commands getButtonData(int button) {
        return buttonData.getOrDefault(button, Commands.EMPTY);
    }

    public Commands getDblButtonData(int button) {
        return dblButtonData.get(button);
    }

    public void setButtonData(int button, Commands data) {
        buttonData.put(button, data);
    }

    public void setDblButtonData(int button, Commands data) {
        dblButtonData.put(button, data);
    }

    /** Commands run when the button is released (push-to-talk); null when nothing is bound. */
    public Commands getReleaseButtonData(int button) {
        return releaseButtonData.get(button);
    }

    public void setReleaseButtonData(int button, Commands data) {
        releaseButtonData.put(button, data);
    }

    /** Commands run when the button is held down for {@code Save.holdInterval}; null when nothing is bound. */
    public Commands getHoldButtonData(int button) {
        return holdButtonData.get(button);
    }

    public void setHoldButtonData(int button, Commands data) {
        holdButtonData.put(button, data);
    }

    public Commands getDialData(int dial) {
        return dialData.get(dial);
    }

    public void setDialData(int dial, Commands data) {
        dialData.put(dial, data);
    }

    /** The actions of every further bank of every control, for code that looks for any use of a target. */
    public StreamEx<Commands> bankCommands() {
        return StreamEx.ofValues(banks).nonNull().flatCollection(ControlBanks::getBanks).nonNull()
                       .flatMap(b -> StreamEx.of(b.getDialData(), b.getButtonData(), b.getDblButtonData(), b.getHoldButtonData(), b.getReleaseButtonData()))
                       .nonNull();
    }
}
