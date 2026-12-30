package com.getpcpanel.device;

import com.getpcpanel.device.provider.pcpanel.DeviceType;

import javax.annotation.Nullable;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.IconService;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.provider.pcpanel.OutputInterpreter;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.LightingChangedToDefaultEvent;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileSwitchedEvent;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.LightingConfig;

import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.event.Event;
import lombok.Getter;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

@Log4j2
public abstract class Device {
    private final SaveService saveService;
    private final OutputInterpreter outputInterpreter;
    private final IconService iconService;
    private final Event<Object> eventBus;
    @Getter protected String serialNumber;
    private final DeviceDescriptor descriptor;
    protected DeviceSave save;
    private volatile LightingConfig lightingConfig;
    /** Draws temporary frames over this device's lighting (a light show, notification lights); null when none does. */
    private final AtomicReference<LightingPainter> painter = new AtomicReference<>();

    protected Device(SaveService saveService, OutputInterpreter outputInterpreter, IconService iconService, Event<Object> eventBus, String serialNum, DeviceSave deviceSave, DeviceDescriptor descriptor) {
        this.saveService = saveService;
        this.outputInterpreter = outputInterpreter;
        this.iconService = iconService;
        this.eventBus = eventBus;
        serialNumber = serialNum;
        save = deviceSave;
        this.descriptor = descriptor;
    }

    public DeviceDescriptor descriptor() {
        return descriptor;
    }

    protected void postInit() {
    }

    public void focusChanged(String from, String to) {
        if (StringUtils.equals(from, to) || switchForApplication(to)) {
            return; // another window of the same app is no change of app
        }
        switchAwayFromApplication(from);
    }

    /**
     * Whether {@code focused}, which is the path of the executable on Windows and macOS, is the app a profile names
     * {@code configured}: the picker stores only a file name there. Two paths have to be the same one.
     */
    static boolean isApp(@Nullable String configured, @Nullable String focused) {
        if (StringUtils.isBlank(configured) || StringUtils.isBlank(focused)) {
            return false;
        }
        if (StringUtils.equalsIgnoreCase(configured, focused)) {
            return true;
        }
        var name = FilenameUtils.getName(configured);
        return name.equals(configured) && StringUtils.equalsIgnoreCase(withoutExe(name), withoutExe(FilenameUtils.getName(focused)));
    }

    private static String withoutExe(String name) {
        return StringUtils.removeEndIgnoreCase(name, ".exe");
    }

    private boolean switchForApplication(String to) {
        var target = StreamEx.of(save.getProfiles())
                             .findFirst(p -> StreamEx.of(p.getActivateApplications()).anyMatch(a -> isApp(a, to)));
        target.filter(p -> p != currentProfile()).ifPresent(p -> switchProfile(p.getName()));
        return target.isPresent();
    }

    private void switchAwayFromApplication(String from) {
        var current = currentProfile();
        if (!current.isFocusBackOnLost() || StreamEx.of(current.getActivateApplications()).noneMatch(a -> isApp(a, from))) {
            return;
        }
        StreamEx.of(save.getProfiles())
                .findFirst(Profile::isMainProfile)
                .filter(p -> p != current)
                .ifPresent(p -> switchProfile(p.getName()));
    }

    public String getDisplayName() {
        return save.getDisplayName();
    }

    public void setDisplayName(String name) {
        save.setDisplayName(name);
    }

    public LightingConfig lightingConfig() {
        if (lightingConfig == null) {
            lightingConfig = currentProfile().lightingConfig();
        }
        return lightingConfig;
    }

    public LightingConfig getSavedLightingConfig() {
        return currentProfile().lightingConfig();
    }

    public void setLighting(LightingConfig config, boolean priority) {
        doSetLighting(config, priority);
    }

    public void setSavedLighting(LightingConfig config) {
        currentProfile().setLightingConfig(config);
        doSetLighting(config, true);
    }

    /** Default lighting for this device, resolved from the descriptor (no {@link DeviceType} needed). */
    private LightingConfig defaultLighting() {
        return LightingConfig.defaultLightingConfig(descriptor);
    }

    private void doSetLighting(LightingConfig config, boolean priority) {
        lightingConfig = config;
        // Lightless devices (e.g. Deej) carry no global lighting; never touch the HID output path.
        if (descriptor.globalLighting() == null) {
            return;
        }
        if (config == null) {
            config = defaultLighting();
            saveService.save();
        }
        paintOrSend(config, priority);
    }

    private void paintOrSend(LightingConfig config, boolean priority) {
        var p = painter.get();
        if (p != null && p.paint(config)) {
            return;
        }
        sendToDevice(config, priority);
    }

    /** Sends {@code config} to the hardware, falling back to the default lighting once if that fails. */
    protected void sendToDevice(LightingConfig config, boolean priority) {
        try {
            outputInterpreter.sendDeviceLighting(serialNumber, deviceType(), config, priority);
        } catch (Exception e) {
            log.error("Unable to send lighting config", e);
            sendDefaultLighting(priority);
        }
    }

    /**
     * Shows {@code frame} on the hardware (color overrides applied as for any lighting) without making it this
     * device's lighting: {@link #lightingConfig()} keeps returning the lighting set last.
     */
    public void showTemporaryLighting(LightingConfig frame) {
        if (descriptor.globalLighting() == null) {
            return;
        }
        try {
            outputInterpreter.sendTemporaryLighting(serialNumber, deviceType(), frame);
        } catch (Exception e) {
            log.debug("Unable to show temporary lighting on {}", serialNumber, e);
        }
    }

    /** Sends this device's lighting again (through the painter, if one draws over it). */
    public void relight() {
        if (descriptor.globalLighting() == null) {
            return;
        }
        var lc = lightingConfig();
        if (lc == null) {
            setLighting(null, true); // falls back to the default lighting
            return;
        }
        paintOrSend(lc, true);
    }

    @Nullable
    public LightingPainter painter() {
        return painter.get();
    }

    /** Makes {@code next} the painter if {@code expected} is the current one; returns whether it did. */
    public boolean replacePainter(@Nullable LightingPainter expected, @Nullable LightingPainter next) {
        return painter.compareAndSet(expected, next);
    }

    /**
     * Draws temporary frames over a device's lighting. While one is set, every {@link #setLighting} call still makes
     * its config the device's lighting, but goes to the painter first; a painter that returns true has sent what the
     * device should show (its frame for that lighting) and the config itself is not sent.
     */
    @FunctionalInterface
    public interface LightingPainter {
        boolean paint(LightingConfig lighting);
    }

    /** Fallback after a failed send. Tried once: if the default fails too (e.g. the device is gone), give up. */
    private void sendDefaultLighting(boolean priority) {
        var fallback = defaultLighting();
        lightingConfig = fallback;
        try {
            outputInterpreter.sendDeviceLighting(serialNumber, deviceType(), fallback, priority);
        } catch (Exception e) {
            log.error("Unable to send the default lighting config either", e);
        }
    }

    public void focusApplicationChanged() {
    }

    public void saveChanged() {
    }

    /**
     * The legacy PCPanel hardware-model enum, or {@code null} for descriptor-only devices (Deej,
     * future generic/MIDI devices) that have no {@link DeviceType}. PCPanel subclasses override it;
     * the rest of {@link Device} no longer requires it (profile/lighting defaults flow through the
     * {@link DeviceDescriptor}).
     */
    @Nullable
    public DeviceType deviceType() {
        return null;
    }

    // Analog indices that have reported at least one real value. getKnobRotation defaults to 0 before the
    // first read, which is indistinguishable from a genuine 0 — so callers that must not act on that
    // not-yet-known 0 (e.g. a brightness dial driving global brightness at connect time) check this first.
    private final java.util.Set<Integer> knobsSeen = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public abstract void setKnobRotation(int paramInt1, int paramInt2);

    public abstract int getKnobRotation(int knob);

    /**
     * Whether {@code knob} sends steps rather than a position (a jog wheel, an encoder without ends). Its position is
     * made up from the steps, only for what needs one; anything that acts on or shows a level uses the steps.
     */
    public boolean sendsSteps(int knob) {
        var descriptor = descriptor();
        return descriptor != null && descriptor.analogInputs().stream().anyMatch(a -> a.index() == knob && a.kind() == com.getpcpanel.device.descriptor.AnalogKind.ENCODER);
    }

    /** Whether {@code knob} has reported a real value yet (vs. the default-0 it reads before any input). */
    public boolean hasKnobRotation(int knob) {
        return knobsSeen.contains(knob);
    }

    /** Subclasses call this from setKnobRotation once a real value has been stored for {@code knob}. */
    protected void markKnobSeen(int knob) {
        knobsSeen.add(knob);
    }

    public abstract void setButtonPressed(int paramInt, boolean paramBoolean);

    public void disconnected() {
    }

    public void switchProfile(@Nullable String profileName) {
        save.setCurrentProfile(profileName).ifPresent(profile -> {
            setLighting(profile.lightingConfig(), true);
            saveService.save();
            eventBus.fire(new LightingChangedToDefaultEvent(serialNumber));
            eventBus.fire(new ProfileSwitchedEvent(serialNumber, profile.getName()));
        });
    }

    public Profile currentProfile() {
        return save.ensureCurrentProfile(this::defaultLighting);
    }
}
