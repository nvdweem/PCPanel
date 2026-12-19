package com.getpcpanel.device.provider.maple;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.Nullable;

import com.getpcpanel.device.descriptor.AnalogInputSpec;
import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.DiscoveryMode;
import com.getpcpanel.device.provider.DeviceProvider;
import com.getpcpanel.device.provider.deej.SerialTransport;
import com.getpcpanel.device.provider.deej.SerialTransport.SerialConnection;
import com.getpcpanel.device.provider.maple.MapleProtocol.JitterFilter;
import com.getpcpanel.device.provider.maple.MapleProtocol.Reading;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.IntStreamEx;
import one.util.streamex.StreamEx;

/**
 * The PCPanel Maple {@link DeviceProvider}: a Mini-shaped panel (four dials, each with a push button, no lights)
 * that talks {@link MapleProtocol} over a serial port. The Maple carries no serial number, so it is added by hand
 * by its port, which is also its identity ({@code maple:COM5}), and reconnected on startup from the save.
 *
 * <p>The device connects as soon as its port opens, since its shape is fixed; a Maple on the wrong port can then
 * still be seen and removed. Each dial's first position is fired
 * as the startup sync ({@code initial}); after that a position passes the dial's {@link JitterFilter}. A button's
 * first state is only recorded and every change after it is a {@link ButtonPressEvent} on the dial's index, as a
 * PCPanel's dial buttons are.
 */
@Log4j2
@ApplicationScoped
public class MapleSerialProvider implements DeviceProvider {
    public static final String PROVIDER_ID = "maple";
    public static final String DEVICE_KIND_ID = "maple";
    public static final String DISPLAY_NAME = "PCPanel Maple";
    public static final int BAUD = 9600;
    public static final String CFG_PORT = "port";

    @Inject SerialTransport transport;
    @Inject SaveService saveService;
    @Inject Event<Object> eventBus;

    private final Map<String, MapleDevice> devices = new ConcurrentHashMap<>();

    @Override
    public String id() {
        return PROVIDER_ID;
    }

    @Override
    public DiscoveryMode discoveryMode() {
        return DiscoveryMode.MANUAL;
    }

    @Override
    public void start() {
        reconnectPersisted();
    }

    @Override
    public void stop() {
        StreamEx.ofValues(devices).forEach(MapleDevice::close);
        devices.clear();
    }

    /** The stable device id of a Maple on {@code portName}, its key in the save. */
    public static String deviceIdFor(String portName) {
        return PROVIDER_ID + ":" + portName;
    }

    public static DeviceDescriptor descriptor() {
        var dials = IntStreamEx.range(0, MapleProtocol.DIAL_COUNT)
                               .mapToObj(i -> new AnalogInputSpec(i, "knob" + i, "K" + (i + 1), AnalogKind.KNOB,
                                       0, MapleProtocol.RAW_MAX, true, null))
                               .toList();
        return new DeviceDescriptor(PROVIDER_ID, DEVICE_KIND_ID, DISPLAY_NAME, dials, List.of(), List.of(), List.of(), null, null);
    }

    private void reconnectPersisted() {
        var save = saveService.get();
        if (save == null) {
            return;
        }
        StreamEx.of(save.getDevices().values())
                .filter(ds -> PROVIDER_ID.equals(ds.getProviderId()))
                .map(DeviceSave::getProviderConfig)
                .nonNull()
                .map(cfg -> cfg.get(CFG_PORT))
                .nonNull()
                .forEach(port -> {
                    try {
                        connect(port, false, null);
                    } catch (Exception e) {
                        log.warn("Unable to reconnect the PCPanel Maple on {}: {}", port, e.getMessage());
                    }
                });
    }

    /** Adds (or reconnects) a Maple on {@code portName} and keeps it in the save. Returns its device id. */
    public synchronized String addManual(String portName, @Nullable String name) {
        return connect(portName, true, name);
    }

    public synchronized void removeManual(String deviceId) {
        var device = devices.remove(deviceId);
        var firedByClose = device != null && device.close();
        var save = saveService.get();
        if (save != null && save.getDevices().remove(deviceId) != null) {
            saveService.save();
        }
        if (!firedByClose) {
            eventBus.fire(new DeviceScanner.DeviceDisconnectedEvent(deviceId));
        }
    }

    private String connect(String portName, boolean persist, @Nullable String name) {
        var deviceId = deviceIdFor(portName);
        var existing = devices.remove(deviceId);
        if (existing != null) {
            existing.close();
        }
        var save = saveService.get();
        var isNew = save == null || !save.getDevices().containsKey(deviceId);
        var device = new MapleDevice(deviceId, portName);
        // Registered before open() so the reader thread's onError() finds it; undone when the port cannot be opened.
        devices.put(deviceId, device);
        try {
            device.open();
        } catch (RuntimeException e) {
            devices.remove(deviceId, device);
            throw e;
        }
        if (persist) {
            persist(deviceId, portName, name, isNew);
        }
        return deviceId;
    }

    private void persist(String deviceId, String portName, @Nullable String name, boolean isNew) {
        var save = saveService.get();
        if (save == null) {
            return;
        }
        var ds = save.getDeviceSave(deviceId);
        if (ds == null) {
            ds = new DeviceSave(save, descriptor());
            save.getDevices().put(deviceId, ds);
        }
        // The connect on open has already created the save of a new device; only a device that had none before
        // takes the name, so re-adding never replaces a later rename.
        if (isNew && name != null && !name.isBlank()) {
            ds.setDisplayName(name.trim());
        }
        ds.setProviderId(PROVIDER_ID);
        ds.setDeviceKindId(DEVICE_KIND_ID);
        ds.setProviderConfig(Map.of(CFG_PORT, portName));
        saveService.save();
    }

    Optional<MapleDevice> device(String deviceId) {
        return Optional.ofNullable(devices.get(deviceId));
    }

    /** One Maple: its serial connection and what it last reported per dial and button. */
    final class MapleDevice {
        private final String deviceId;
        private final String portName;
        private final JitterFilter[] dials = StreamEx.generate(JitterFilter::new).limit(MapleProtocol.DIAL_COUNT).toArray(JitterFilter[]::new);
        private final boolean[] dialSeen = new boolean[MapleProtocol.DIAL_COUNT];
        private final Boolean[] pressed = new Boolean[MapleProtocol.DIAL_COUNT];
        @Nullable private volatile SerialConnection connection;
        // close() runs on the reader thread (onError) and on callers (remove, stop, reconnect); the CAS fires the
        // disconnect once.
        private final AtomicBoolean connected = new AtomicBoolean(false);
        private volatile boolean closed;

        MapleDevice(String deviceId, String portName) {
            this.deviceId = deviceId;
            this.portName = portName;
        }

        synchronized void open() {
            connection = transport.open(portName, BAUD, this::onLine, this::onError);
            if (!closed && connected.compareAndSet(false, true)) {
                eventBus.fire(new DeviceScanner.DeviceConnectedEvent(deviceId, null, descriptor()));
            }
        }

        /** Handles one line; anything that is not a Maple reading is skipped. */
        synchronized void onLine(String line) {
            try {
                var reading = MapleProtocol.parse(line);
                if (reading == null || closed) {
                    return;
                }
                switch (reading.kind()) {
                    case DIAL -> onDial(reading);
                    case BUTTON -> onButton(reading);
                }
            } catch (Throwable t) {
                log.error("Error handling PCPanel Maple line on {}", portName, t);
            }
        }

        private void onDial(Reading reading) {
            var dial = reading.dial();
            if (!dials[dial].accept(reading.value())) {
                return;
            }
            var initial = !dialSeen[dial];
            dialSeen[dial] = true;
            eventBus.fire(new KnobRotateEvent(deviceId, dial, MapleProtocol.normalize(reading.value()), initial));
        }

        private void onButton(Reading reading) {
            var dial = reading.dial();
            var was = pressed[dial];
            var now = reading.pressed();
            pressed[dial] = now;
            if (was != null && was != now) {
                eventBus.fire(new ButtonPressEvent(deviceId, dial, now));
            }
        }

        private void onError(Throwable t) {
            log.warn("PCPanel Maple serial error on {}: {}", portName, t.getMessage());
            close();
            devices.remove(deviceId, this);
        }

        /** Closes the port and fires the disconnect if the device had connected; returns whether it fired it. */
        boolean close() {
            closed = true;
            var c = connection;
            connection = null;
            if (c != null) {
                try {
                    c.close();
                } catch (Exception e) {
                    log.debug("Error closing the PCPanel Maple connection on {}", portName, e);
                }
            }
            if (connected.compareAndSet(true, false)) {
                eventBus.fire(new DeviceScanner.DeviceDisconnectedEvent(deviceId));
                return true;
            }
            return false;
        }
    }
}
