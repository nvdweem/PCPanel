package com.getpcpanel.device.provider.midi.platform.osx;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

import com.getpcpanel.device.provider.midi.MidiByteParser;
import com.getpcpanel.device.provider.midi.MidiPortPairing;
import com.getpcpanel.device.provider.midi.MidiPortPairing.Paired;
import com.getpcpanel.device.provider.midi.MidiPortPairing.RawPort;
import com.getpcpanel.device.provider.midi.MidiTransport;
import com.getpcpanel.platform.MacBuild;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.mac.CoreFoundation;
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * The macOS {@link MidiTransport}, over CoreMIDI. A device's sources and destinations are paired by their entity, the
 * device part they belong to; endpoints without one (virtual ones) are paired by name.
 *
 * <p>The client is created on a thread of its own that then runs its run loop: CoreMIDI delivers setup changes there,
 * and without them the endpoint list would not follow devices being plugged in and out.
 *
 * <p>CoreMIDI calls the read proc on its own high-priority thread; it only copies the packets and hands them to a
 * thread of the connection's own, where they are parsed and delivered.
 */
@Log4j2
@MacBuild
@ApplicationScoped
public class OsxMidiTransport implements MidiTransport {
    private static final String CLIENT_NAME = "PCPanel";

    private int client;
    private final Set<OsxConnection> connections = ConcurrentHashMap.newKeySet();
    private volatile boolean unavailableLogged;

    private record Endpoint(int ref, int entity) {
    }

    @Override
    public List<MidiPortInfo> listPorts() {
        try {
            var pairs = pairs();
            endReplaced(pairs);
            return pairs.stream().map(p -> new MidiPortInfo(p.id(), p.name(), p.in() != null, p.out() != null)).toList();
        } catch (Throwable t) {
            if (!unavailableLogged) {
                unavailableLogged = true;
                log.warn("MIDI unavailable (CoreMIDI): {}", t.toString());
            }
            return List.of();
        }
    }

    /**
     * Ends each connection to a device that is listed under the same id but with other endpoints: it went away and came
     * back since the last look, and nothing reaches the connection any more.
     */
    private void endReplaced(List<Paired> pairs) {
        for (var connection : connections) {
            if (pairs.stream().anyMatch(p -> p.id().equals(connection.id) && !connection.uses(p))) {
                connection.listener.onError(new IllegalStateException("the device was connected again"));
                connection.close();
            }
        }
    }

    private List<Paired> pairs() {
        client();
        var midi = CoreMidi.INSTANCE;
        var sources = new ArrayList<RawPort>();
        for (long i = 0, n = midi.MIDIGetNumberOfSources(); i < n; i++) {
            sources.add(rawPort(midi.MIDIGetSource(i)));
        }
        var destinations = new ArrayList<RawPort>();
        for (long i = 0, n = midi.MIDIGetNumberOfDestinations(); i < n; i++) {
            destinations.add(rawPort(midi.MIDIGetDestination(i)));
        }
        return MidiPortPairing.pair(sources, destinations, (in, out) -> {
            var entity = ((Endpoint) in.handle()).entity();
            return entity != 0 && entity == ((Endpoint) out.handle()).entity();
        });
    }

    private static RawPort rawPort(int endpoint) {
        var midi = CoreMidi.INSTANCE;
        var entity = new IntByReference();
        if (midi.MIDIEndpointGetEntity(endpoint, entity) != 0) {
            entity.setValue(0);
        }
        return new RawPort(displayName(endpoint), new Endpoint(endpoint, entity.getValue()));
    }

    private static String displayName(int endpoint) {
        var value = new PointerByReference();
        if (CoreMidi.INSTANCE.MIDIObjectGetStringProperty(endpoint, CoreMidi.displayNameProperty(), value) != 0 || value.getValue() == null) {
            return "MIDI " + endpoint;
        }
        var string = new CFStringRef(value.getValue());
        try {
            return string.stringValue();
        } finally {
            CoreFoundation.INSTANCE.CFRelease(string);
        }
    }

    private synchronized int client() {
        if (client == 0) {
            var created = new CompletableFuture<Integer>();
            var thread = new Thread(() -> {
                try {
                    var ref = new IntByReference();
                    var name = CFStringRef.createCFString(CLIENT_NAME);
                    try {
                        check(CoreMidi.INSTANCE.MIDIClientCreate(name, null, null, ref), "MIDIClientCreate");
                    } finally {
                        CoreFoundation.INSTANCE.CFRelease(name);
                    }
                    created.complete(ref.getValue());
                } catch (Throwable t) {
                    created.completeExceptionally(t);
                    return;
                }
                CoreMidi.RunLoop.INSTANCE.CFRunLoopRun();
            }, "pcpanel-coremidi");
            thread.setDaemon(true);
            thread.start();
            try {
                client = created.get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("Cannot create the CoreMIDI client: " + e, e);
            }
        }
        return client;
    }

    private static void check(int status, String call) {
        if (status != 0) {
            throw new IllegalStateException(call + " failed: OSStatus " + status);
        }
    }

    @Override
    public MidiConnection open(String id, MidiListener listener) {
        Paired port;
        try {
            port = pairs().stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
        } catch (Throwable t) {
            throw new IllegalStateException("MIDI unavailable: " + t, t);
        }
        if (port == null) {
            throw new IllegalStateException("No MIDI device " + id);
        }
        var connection = new OsxConnection(id, port, listener, client());
        connections.add(connection);
        return connection;
    }

    private final class OsxConnection implements MidiConnection {
        private final String id;
        @Nullable private final Endpoint source;
        @Nullable private final Endpoint destination;
        private final ExecutorService reader;
        private final MidiByteParser parser;
        private final MidiListener listener;
        // Held so the callback is not collected while CoreMIDI can call it.
        private final CoreMidi.MIDIReadProc readProc = this::onPackets;
        private int inputPort;
        private int outputPort;
        private volatile boolean open = true;

        OsxConnection(String id, Paired port, MidiListener listener, int client) {
            this.id = id;
            this.listener = listener;
            source = port.in() == null ? null : (Endpoint) port.in().handle();
            destination = port.out() == null ? null : (Endpoint) port.out().handle();
            parser = new MidiByteParser(listener);
            reader = Executors.newSingleThreadExecutor(r -> {
                var thread = new Thread(r, "pcpanel-midi-in-" + port.name());
                thread.setDaemon(true);
                return thread;
            });
            var midi = CoreMidi.INSTANCE;
            var ref = new IntByReference();
            var name = CFStringRef.createCFString(CLIENT_NAME + " " + id);
            try {
                if (destination != null) {
                    check(midi.MIDIOutputPortCreate(client, name, ref), "MIDIOutputPortCreate");
                    outputPort = ref.getValue();
                }
                if (source != null) {
                    check(midi.MIDIInputPortCreate(client, name, readProc, null, ref), "MIDIInputPortCreate");
                    inputPort = ref.getValue();
                    check(midi.MIDIPortConnectSource(inputPort, source.ref(), null), "MIDIPortConnectSource");
                }
            } catch (RuntimeException e) {
                close();
                throw e;
            } finally {
                CoreFoundation.INSTANCE.CFRelease(name);
            }
        }

        private boolean uses(Paired port) {
            return Objects.equals(source, port.in() == null ? null : port.in().handle())
                    && Objects.equals(destination, port.out() == null ? null : port.out().handle());
        }

        private void onPackets(Pointer list, Pointer refCon, Pointer connRefCon) {
            try {
                var packets = new ArrayList<byte[]>();
                MidiPacketList.forEachPacket(list, packets::add, Platform.isARM());
                reader.execute(() -> {
                    for (var packet : packets) {
                        parser.feed(packet, 0, packet.length);
                    }
                });
            } catch (Throwable t) {
                listener.onError(t);
            }
        }

        @Override
        public String deviceId() {
            return id;
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public boolean canSend() {
            return destination != null;
        }

        @Override
        public void send(MidiMessage message) {
            var bytes = MidiByteParser.encode(message);
            sendBytes(bytes);
        }

        @Override
        public void sendSysex(byte[] data) {
            sendBytes(data);
        }

        private synchronized void sendBytes(byte[] data) {
            if (!open || destination == null) {
                return;
            }
            for (var offset = 0; offset < data.length; offset += MidiPacketList.MAX_PACKET_DATA) {
                var length = Math.min(MidiPacketList.MAX_PACKET_DATA, data.length - offset);
                var status = CoreMidi.INSTANCE.MIDISend(outputPort, destination.ref(), MidiPacketList.of(data, offset, length));
                if (status != 0) {
                    log.debug("MIDI send failed: OSStatus {}", status);
                    return;
                }
            }
        }

        @Override
        public synchronized void close() {
            if (!open) {
                return;
            }
            open = false;
            connections.remove(this);
            var midi = CoreMidi.INSTANCE;
            if (inputPort != 0) {
                if (source != null) {
                    midi.MIDIPortDisconnectSource(inputPort, source.ref());
                }
                midi.MIDIPortDispose(inputPort);
            }
            if (outputPort != 0) {
                midi.MIDIPortDispose(outputPort);
            }
            reader.shutdown();
            try {
                reader.awaitTermination(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
