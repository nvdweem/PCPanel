package com.getpcpanel.device.provider.maple;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.NotificationOptions;
import jakarta.enterprise.util.TypeLiteral;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.device.provider.deej.SerialTransport;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceConnectedEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceDisconnectedEvent;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

class MapleSerialProviderTest {
    /** What a Maple sends when its port is opened, as described in issue #23. */
    private static final List<String> STARTUP = List.of("b3 1", "b2 1", "b1 1", "b0 1", "v3 50", "v2 61", "v1 50", "v0 17");

    private MapleSerialProvider provider;
    private FakeSerialTransport transport;
    private RecordingEvent events;
    private Save save;

    @BeforeEach
    void setUp() {
        provider = new MapleSerialProvider();
        transport = new FakeSerialTransport();
        events = new RecordingEvent();
        save = new Save();
        provider.transport = transport;
        provider.eventBus = events;
        provider.saveService = new SaveService() {
            @Override public Save get() { return save; }
            @Override public void save() { }
        };
    }

    private void feed(String... lines) {
        for (var line : lines) {
            transport.feed(line + "\r\n");
        }
    }

    @Test
    void opensTheGivenPortAt9600Baud() {
        provider.addManual("COM5", null);
        assertEquals("COM5", transport.port);
        assertEquals(9600, transport.baud);
    }

    @Test
    void connectsAsSoonAsThePortOpensAsAMiniShapedLightlessPanel() {
        var id = provider.addManual("COM5", null);

        var connect = events.first(DeviceConnectedEvent.class);
        assertNotNull(connect);
        assertEquals(id, connect.serialNum());
        var d = connect.descriptor();
        assertEquals("maple", d.providerId());
        assertEquals("PCPanel Maple", d.displayName());
        assertEquals(4, d.analogInputs().size());
        assertTrue(d.analogInputs().stream().allMatch(a -> a.kind() == AnalogKind.KNOB && a.hasButton()));
        assertTrue(d.analogInputs().stream().allMatch(a -> a.sourceMin() == 0 && a.sourceMax() == 100));
        assertTrue(d.digitalInputs().isEmpty());
        assertTrue(d.lightOutputs().isEmpty());
        assertNull(d.globalLighting());
    }

    @Test
    void theStartupReportSyncsEveryDialAndPressesNothing() {
        var id = provider.addManual("COM5", null);
        feed(STARTUP.toArray(String[]::new));

        assertEquals(1, events.all(DeviceConnectedEvent.class).size());
        assertEquals(List.of(
                new KnobRotateEvent(id, 3, MapleProtocol.normalize(50), true),
                new KnobRotateEvent(id, 2, MapleProtocol.normalize(61), true),
                new KnobRotateEvent(id, 1, MapleProtocol.normalize(50), true),
                new KnobRotateEvent(id, 0, MapleProtocol.normalize(17), true)), events.all(KnobRotateEvent.class));
        assertTrue(events.all(ButtonPressEvent.class).isEmpty(), "the reported released state is not a release");
    }

    @Test
    void dialMovesAfterTheStartupAreNotInitial() {
        var id = provider.addManual("COM5", null);
        feed(STARTUP.toArray(String[]::new));
        events.clear();

        feed("v0 19", "v0 20");

        assertEquals(List.of(
                new KnobRotateEvent(id, 0, MapleProtocol.normalize(19), false),
                new KnobRotateEvent(id, 0, MapleProtocol.normalize(20), false)), events.all(KnobRotateEvent.class));
    }

    @Test
    void jitteringDialFiresNothing() {
        provider.addManual("COM5", null);
        feed(STARTUP.toArray(String[]::new));
        events.clear();

        feed("v2 62", "v2 61", "v2 62", "v2 61", "v2 62");

        assertTrue(events.all(KnobRotateEvent.class).isEmpty());
    }

    @Test
    void zeroIsPressedAndOneReleased() {
        var id = provider.addManual("COM5", null);
        feed(STARTUP.toArray(String[]::new));

        feed("b2 0", "b2 1");

        assertEquals(List.of(new ButtonPressEvent(id, 2, true), new ButtonPressEvent(id, 2, false)), events.all(ButtonPressEvent.class));
    }

    @Test
    void aRepeatedButtonStateFiresOnce() {
        var id = provider.addManual("COM5", null);
        feed(STARTUP.toArray(String[]::new));

        feed("b0 0", "b0 0");

        assertEquals(List.of(new ButtonPressEvent(id, 0, true)), events.all(ButtonPressEvent.class));
    }

    @Test
    void worksWithoutAStartupReport() {
        var id = provider.addManual("COM5", null);

        feed("v1 30", "b1 0", "b1 1");

        assertEquals(1, events.all(DeviceConnectedEvent.class).size());
        assertEquals(List.of(new KnobRotateEvent(id, 1, MapleProtocol.normalize(30), true)), events.all(KnobRotateEvent.class));
        assertEquals(List.of(new ButtonPressEvent(id, 1, false)), events.all(ButtonPressEvent.class),
                "the first state seen is taken as the button's state");
    }

    @Test
    void garbageFiresNothing() {
        provider.addManual("COM5", null);
        events.clear();
        feed("hello", "0|512|1023", "v9 50", "");
        assertTrue(events.all(Object.class).isEmpty());
    }

    @Test
    void aSilentPortStillShowsTheDeviceSoItCanBeRemoved() {
        var id = provider.addManual("COM5", null);
        assertEquals(1, events.all(DeviceConnectedEvent.class).size());

        provider.removeManual(id);

        assertEquals(List.of(new DeviceDisconnectedEvent(id)), events.all(DeviceDisconnectedEvent.class));
        assertFalse(save.getDevices().containsKey(id));
    }

    @Test
    void theNameSurvivesTheConnectCreatingTheSave() {
        events.onFire = e -> {
            if (e instanceof DeviceConnectedEvent c && !save.getDevices().containsKey(c.serialNum())) {
                save.createSaveForNewDevice(c.serialNum(), c.descriptor()); // as DeviceHolder does
            }
        };

        var id = provider.addManual("COM5", "Desk Maple");

        assertEquals("Desk Maple", save.getDevices().get(id).getDisplayName());
    }

    @Test
    void addingKeepsThePortAndNameInTheSave() {
        var id = provider.addManual("COM5", "Desk Maple");

        assertEquals("maple:COM5", id);
        var ds = save.getDevices().get(id);
        assertNotNull(ds);
        assertEquals("maple", ds.getProviderId());
        assertEquals("maple", ds.getDeviceKindId());
        assertEquals(Map.of("port", "COM5"), ds.getProviderConfig());
        assertEquals("Desk Maple", ds.getDisplayName());
    }

    @Test
    void reAddingKeepsALaterRename() {
        var id = provider.addManual("COM5", "Desk Maple");
        save.getDevices().get(id).setDisplayName("Renamed");

        provider.addManual("COM5", "Desk Maple");

        assertEquals("Renamed", save.getDevices().get(id).getDisplayName());
    }

    @Test
    void reconnectsSavedMaplesOnStart() {
        var ds = new DeviceSave(save, MapleSerialProvider.descriptor());
        ds.setProviderConfig(Map.of("port", "COM7"));
        save.getDevices().put("maple:COM7", ds);

        provider.start();

        assertEquals("COM7", transport.port);
        assertTrue(provider.device("maple:COM7").isPresent());
    }

    @Test
    void removingDisconnectsAndForgets() {
        var id = provider.addManual("COM5", null);
        feed("v0 10");
        events.clear();

        provider.removeManual(id);

        assertEquals(List.of(new DeviceDisconnectedEvent(id)), events.all(DeviceDisconnectedEvent.class));
        assertFalse(save.getDevices().containsKey(id));
        assertTrue(transport.closed);
        assertTrue(provider.device(id).isEmpty());
    }

    @Test
    void aSerialErrorDisconnectsOnceAndLateLinesAreIgnored() {
        var id = provider.addManual("COM5", null);
        feed("v0 10");
        events.clear();

        transport.fail(new RuntimeException("unplugged"));
        feed("v0 40");

        assertEquals(List.of(new DeviceDisconnectedEvent(id)), events.all(Object.class));
        assertTrue(provider.device(id).isEmpty());
        assertTrue(save.getDevices().containsKey(id), "an unplugged Maple stays in the save");
    }

    private static final class FakeSerialTransport implements SerialTransport {
        private Consumer<String> onLine;
        private Consumer<Throwable> onError;
        String port;
        int baud;
        boolean closed;

        @Override
        public List<PortInfo> listPorts() {
            return List.of(new PortInfo("COM5", "USB Serial Device"));
        }

        @Override
        public SerialConnection open(String portName, int baud, Consumer<String> onLine, Consumer<Throwable> onError) {
            this.port = portName;
            this.baud = baud;
            this.onLine = onLine;
            this.onError = onError;
            closed = false;
            return new SerialConnection() {
                @Override public String portName() { return portName; }
                @Override public boolean isOpen() { return !closed; }
                @Override public void close() { closed = true; }
            };
        }

        void feed(String line) {
            onLine.accept(line);
        }

        void fail(Throwable t) {
            onError.accept(t);
        }
    }

    private static final class RecordingEvent implements Event<Object> {
        private final List<Object> fired = new ArrayList<>();
        Consumer<Object> onFire = e -> { };

        @Override public void fire(Object event) { fired.add(event); onFire.accept(event); }
        @Override public <U> CompletionStage<U> fireAsync(U event) { fired.add(event); return null; }
        @Override public <U> CompletionStage<U> fireAsync(U event, NotificationOptions options) { fired.add(event); return null; }
        @Override public Event<Object> select(Annotation... qualifiers) { return this; }
        @Override public <U> Event<U> select(Class<U> subtype, Annotation... qualifiers) { throw new UnsupportedOperationException(); }
        @Override public <U> Event<U> select(TypeLiteral<U> subtype, Annotation... qualifiers) { throw new UnsupportedOperationException(); }

        void clear() { fired.clear(); }

        <T> List<T> all(Class<T> type) {
            return fired.stream().filter(type::isInstance).map(type::cast).toList();
        }

        <T> T first(Class<T> type) {
            var all = all(type);
            return all.isEmpty() ? null : all.getFirst();
        }
    }
}
