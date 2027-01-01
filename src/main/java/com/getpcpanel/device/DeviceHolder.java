package com.getpcpanel.device;

import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.device.provider.pcpanel.OutputInterpreter;
import com.getpcpanel.device.feedback.ControlPositionEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.profile.WindowFocusChangedEvent;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.PcPanelDeviceFactory;
import com.getpcpanel.device.Device;
import com.getpcpanel.alerts.NotificationMigration;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.concurrent.Debouncer;

import lombok.RequiredArgsConstructor;
import one.util.streamex.EntryStream;
import one.util.streamex.StreamEx;

@ApplicationScoped
public class DeviceHolder {
    private final Map<String, Device> devices = new ConcurrentHashMap<>();
    @Inject SaveService saveService;
    @Inject Debouncer debouncer;
    @Inject PcPanelDeviceFactory pcPanelDeviceFactory;
    @Inject GenericDeviceFactory genericDeviceFactory;
    @Inject OutputInterpreter outputInterpreter;
    @Inject Event<Object> eventBus;
    @Inject BaseLayerService baseLayer;

    public Optional<Device> getDevice(String key) {
        return Optional.ofNullable(devices.get(key));
    }

    public int size() {
        return devices.size();
    }

    public Collection<Device> values() {
        return devices.values();
    }

    @Priority(1)
    public void deviceAdded(@Observes DeviceScanner.DeviceConnectedEvent event) {
        var save = saveService.get();
        if (!save.getDevices().containsKey(event.serialNum()))
            save.createSaveForNewDevice(event.serialNum(), event.descriptor());
        var deviceSave = save.getDeviceSave(event.serialNum());
        // Self-identifying persistence (Phase 2): back-fill identity/capabilities from the just-
        // connected descriptor for legacy saves (migrated providerId only) or whenever the hardware
        // now reports something different. Persist so a later disconnect can still render the device.
        // The backfill above already mutated the in-memory Save; only the persist (and the SaveEvent it
        // fires) is deferred. It must not run synchronously here: this observer runs on the device
        // provider's thread, and SaveEvent observers (OBS/MQTT/WaveLink/OSC reconfigure logic) running
        // re-entrantly on that thread can deadlock it (the same shape as a past startup hang).
        var movedAlerts = NotificationMigration.moveLegacy(save, deviceSave, event.descriptor()); // a device saved before it kept its descriptor
        if (backfillIdentity(deviceSave, event.descriptor()) | movedAlerts) {
            debouncer.debounce("DeviceHolder.identityBackfillSave", saveService::save, 500, TimeUnit.MILLISECONDS);
        }
        var descriptor = event.descriptor();
        var isPcPanel = DescriptorFactory.PROVIDER_ID.equals(descriptor.providerId());
        // Route construction by provider: PCPanel keeps its model subclasses (path byte-for-byte
        // unchanged); everything else gets a descriptor-only GenericDevice. The HID-only post-connect
        // steps (init packet + push lighting) run only for a lighting-capable PCPanel/HID device; a
        // lightless device (Deej) has no output channel and skips both.
        var device = isPcPanel
                ? pcPanelDeviceFactory.build(event.serialNum(), deviceSave, descriptor)
                : genericDeviceFactory.build(event.serialNum(), deviceSave, descriptor);
        // A descriptor-only device (MIDI/Deej) grows its descriptor as new controls are learned, which
        // re-fires DeviceConnectedEvent and rebuilds the device here with a zeroed rotation array. Carry
        // the previously-learned knob positions forward so prior controls don't snap back to 0.
        carryKnobRotationsForward(devices.get(event.serialNum()), device, descriptor);
        devices.put(event.serialNum(), device);
        if (isPcPanel && descriptor.globalLighting() != null) {
            outputInterpreter.sendInit(event.serialNum());
            device.setLighting(device.lightingConfig(), true);
        }
        eventBus.fire(new DeviceFullyConnectedEvent(device));
    }

    /**
     * Populates {@link DeviceSave}'s provider identity and capability snapshot from a live
     * descriptor. Pure (no I/O); returns {@code true} when anything changed so the caller can decide
     * whether to persist. Safe to call on the CDI event thread.
     */
    static boolean backfillIdentity(DeviceSave deviceSave, DeviceDescriptor descriptor) {
        var changed = false;
        if (!descriptor.providerId().equals(deviceSave.getProviderId())) {
            deviceSave.setProviderId(descriptor.providerId());
            changed = true;
        }
        if (!descriptor.deviceKindId().equals(deviceSave.getDeviceKindId())) {
            deviceSave.setDeviceKindId(descriptor.deviceKindId());
            changed = true;
        }
        if (!descriptor.equals(deviceSave.getCapabilities())) {
            deviceSave.setCapabilities(descriptor);
            changed = true;
        }
        return changed;
    }

    /**
     * Copies already-known analog knob positions from a device being replaced to its rebuilt successor
     * (same serial). Generic devices grow their descriptor as controls are learned, each grow rebuilding
     * the device with a fresh zeroed rotation array; without this, previously-learned controls would snap
     * back to 0 until physically moved again. Only genuinely-read indices (per {@code hasKnobRotation})
     * are carried, so a not-yet-read control stays unread on the successor too.
     */
    private static void carryKnobRotationsForward(@Nullable Device previous, Device next, DeviceDescriptor descriptor) {
        if (previous == null || previous == next) {
            return;
        }
        for (var input : descriptor.analogInputs()) {
            var i = input.index();
            if (previous.hasKnobRotation(i)) {
                next.setKnobRotation(i, previous.getKnobRotation(i));
            }
        }
    }

    public void onDeviceDisconnected(@Observes DeviceScanner.DeviceDisconnectedEvent event) {
        var device = devices.remove(event.serialNum());
        if (device != null) {
            device.disconnected();
        }
    }

    /** First, so whoever is told of it finds the device there already. */
    void onControlPosition(@Observes @Priority(1) ControlPositionEvent event) {
        getDevice(event.serial()).ifPresent(device -> device.setKnobRotation(event.index(), event.value()));
    }

    public void focusApplicationChanged(@Observes WindowFocusChangedEvent event) {
        devices.values().forEach(Device::focusApplicationChanged);
    }

    public void saveChanged(@Observes SaveService.SaveEvent event) {
        devices.values().forEach(Device::saveChanged);
    }

    public Collection<Device> all() {
        return devices.values();
    }

    private <T extends Command> EntryStream<DeviceAndDial, T> buildCommandStream(Class<T> clazz) {
        return StreamEx.of(all())
                       .mapToEntry(Device::getSerialNumber).invert()
                       .mapValues(d -> d.currentProfile())
                       .flatMapKeyValue((id, profile) -> EntryStream.of(dialData(id, profile)).mapKeys(d -> new DeviceAndDial(id, d)))
                       .mapToEntry(Map.Entry::getKey, Map.Entry::getValue)
                       .flatMapValues(d -> Commands.cmds(d).stream())
                       .selectValues(clazz);
    }

    /** The dial actions each control runs now: its active bank's, or the base layer's where the profile has none. */
    private Map<Integer, Commands> dialData(String serial, Profile profile) {
        return baseLayer == null ? profile.getDialData() : baseLayer.effectiveDialData(serial, profile);
    }

    public <T extends Command> boolean hasCommandsOf(Class<T> clazz, Predicate<T> filter) {
        return buildCommandStream(clazz).values().anyMatch(filter);
    }

    public <T extends Command> void triggerCommandsOf(Class<T> clazz, Function<EntryStream<DeviceAndDial, T>, EntryStream<DeviceAndDial, T>> chain) {
        triggerCommandsOf(clazz, chain, false);
    }

    /**
     * Re-runs the dials holding such a command at their current position. {@code initial} runs them as a sync rather
     * than a movement: no overlay, and "no volume jumps" does not hold them back. A dial that has not reported its
     * position yet is left to its own first reading, and a control that sends steps has no position to run them at. Nor has
     * a virtual device's: nothing says it still stands for the level its target has.
     */
    public <T extends Command> void triggerCommandsOf(Class<T> clazz, Function<EntryStream<DeviceAndDial, T>, EntryStream<DeviceAndDial, T>> chain, boolean initial) {
        buildCommandStream(clazz)
                .chain(chain)
                .removeKeys(idAndDial -> VirtualDevices.isVirtual(idAndDial.id()))
                .forKeyValue((idAndDial, cmd) -> getDevice(idAndDial.id()).filter(d -> d.hasKnobRotation(idAndDial.dial()) && !d.sendsSteps(idAndDial.dial())).ifPresent(device -> {
                    var current = device.getKnobRotation(idAndDial.dial());
                    eventBus.fire(new DeviceCommunicationHandler.KnobRotateEvent(idAndDial.id(), idAndDial.dial(), current, initial));
                }));
    }

    public record DeviceAndDial(String id, int dial) {
    }

    public record DeviceFullyConnectedEvent(Device device) {
    }
}
