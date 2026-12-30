package com.getpcpanel.device.provider.midi.platform.linux;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.getpcpanel.device.provider.midi.MidiByteParser;
import com.getpcpanel.device.provider.midi.MidiTransport;
import com.getpcpanel.platform.LinuxBuild;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.log4j.Log4j2;

/**
 * The Linux {@link MidiTransport}, over the ALSA sequencer. A device is a sequencer port; one port that can be read
 * and written is one device, so no name pairing is needed. Its id is {@code "<client>: <port>"}.
 *
 * <p>Each open device gets sequencer clients of its own: one whose port is connected from the device and read by a
 * thread (polling with a timeout, so closing stops it), and one whose port is connected to the device for output.
 * Messages are converted with ALSA's own MIDI event encoder and decoder. Without {@code libasound} or the sequencer
 * ({@code /dev/snd/seq}) the transport lists nothing.
 */
@Log4j2
@LinuxBuild
@ApplicationScoped
public class AlsaMidiTransport implements MidiTransport {
    private static final String CLIENT_NAME = "PCPanel";
    private static final int BUFFER_SIZE = MidiByteParser.MAX_SYSEX;
    private static final int POLL_TIMEOUT_MS = 200;

    /** Our own sequencer clients, never listed as devices. */
    private final Set<Integer> ownClients = ConcurrentHashMap.newKeySet();
    /** The connections that are open, to end one whose device was plugged in again. */
    private final Set<AlsaConnection> connections = ConcurrentHashMap.newKeySet();
    private volatile boolean unavailableLogged;

    private record AlsaPort(String id, String name, int client, int port, boolean input, boolean output) {
    }

    @Override
    public List<MidiPortInfo> listPorts() {
        try {
            var ports = ports();
            endReplaced(ports);
            return ports.stream().map(p -> new MidiPortInfo(p.id(), p.name(), p.input(), p.output())).toList();
        } catch (Throwable t) {
            if (!unavailableLogged) {
                unavailableLogged = true;
                log.info("MIDI unavailable (ALSA sequencer): {}", t.toString());
            }
            return List.of();
        }
    }

    /**
     * Ends each connection to a device that went away and came back since the last look (a mode switch on the device, a
     * quick replug). A sound card keeps its client number, so only its lost subscription tells.
     */
    private void endReplaced(List<AlsaPort> ports) {
        for (var connection : connections) {
            var port = ports.stream().filter(p -> p.id().equals(connection.id)).findFirst().orElse(null);
            if (port != null && connection.lost(port)) {
                connection.listener.onError(new IllegalStateException("the device was connected again"));
                connection.close();
            }
        }
    }

    private List<AlsaPort> ports() {
        var alsa = AlsaSeq.INSTANCE;
        var seq = openSeq(AlsaSeq.SND_SEQ_OPEN_OUTPUT, 0);
        var clientRef = new PointerByReference();
        var portRef = new PointerByReference();
        alsa.snd_seq_client_info_malloc(clientRef);
        alsa.snd_seq_port_info_malloc(portRef);
        var clientInfo = clientRef.getValue();
        var portInfo = portRef.getValue();
        var result = new ArrayList<AlsaPort>();
        var seen = new HashMap<String, Integer>();
        try {
            alsa.snd_seq_client_info_set_client(clientInfo, -1);
            while (alsa.snd_seq_query_next_client(seq, clientInfo) >= 0) {
                var client = alsa.snd_seq_client_info_get_client(clientInfo);
                var clientName = alsa.snd_seq_client_info_get_name(clientInfo);
                if (client == 0 || ownClients.contains(client) || "Midi Through".equals(clientName)) {
                    continue;
                }
                alsa.snd_seq_port_info_set_client(portInfo, client);
                alsa.snd_seq_port_info_set_port(portInfo, -1);
                while (alsa.snd_seq_query_next_port(seq, portInfo) >= 0) {
                    var caps = alsa.snd_seq_port_info_get_capability(portInfo);
                    var type = alsa.snd_seq_port_info_get_type(portInfo);
                    var input = (caps & (AlsaSeq.CAP_READ | AlsaSeq.CAP_SUBS_READ)) == (AlsaSeq.CAP_READ | AlsaSeq.CAP_SUBS_READ);
                    var output = (caps & (AlsaSeq.CAP_WRITE | AlsaSeq.CAP_SUBS_WRITE)) == (AlsaSeq.CAP_WRITE | AlsaSeq.CAP_SUBS_WRITE);
                    var midi = (type & (AlsaSeq.TYPE_MIDI_GENERIC | AlsaSeq.TYPE_HARDWARE | AlsaSeq.TYPE_SOFTWARE)) != 0;
                    if ((caps & AlsaSeq.CAP_NO_EXPORT) != 0 || !midi || !(input || output)) {
                        continue;
                    }
                    var name = alsa.snd_seq_port_info_get_name(portInfo);
                    var base = clientName + ": " + name;
                    var count = seen.merge(base, 1, Integer::sum);
                    result.add(new AlsaPort(count == 1 ? base : base + " #" + count, name, client, alsa.snd_seq_port_info_get_port(portInfo), input, output));
                }
            }
        } finally {
            alsa.snd_seq_port_info_free(portInfo);
            alsa.snd_seq_client_info_free(clientInfo);
            closeSeq(seq);
        }
        return result;
    }

    private Pointer openSeq(int streams, int mode) {
        var alsa = AlsaSeq.INSTANCE;
        var ref = new PointerByReference();
        var result = alsa.snd_seq_open(ref, "default", streams, mode);
        if (result < 0) {
            throw new IllegalStateException("Cannot open the ALSA sequencer: error " + result);
        }
        var seq = ref.getValue();
        alsa.snd_seq_set_client_name(seq, CLIENT_NAME);
        ownClients.add(alsa.snd_seq_client_id(seq));
        return seq;
    }

    private void closeSeq(Pointer seq) {
        var alsa = AlsaSeq.INSTANCE;
        ownClients.remove(alsa.snd_seq_client_id(seq));
        alsa.snd_seq_close(seq);
    }

    @Override
    public MidiConnection open(String id, MidiListener listener) {
        AlsaPort port;
        try {
            port = ports().stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
        } catch (Throwable t) {
            throw new IllegalStateException("MIDI unavailable: " + t, t);
        }
        if (port == null) {
            throw new IllegalStateException("No MIDI device " + id);
        }
        Output output = null;
        Input input = null;
        try {
            if (port.output()) {
                output = new Output(port);
            }
            if (port.input()) {
                input = new Input(port, listener);
            }
        } catch (RuntimeException e) {
            if (output != null) {
                output.close();
            }
            throw e;
        }
        var connection = new AlsaConnection(id, listener, input, output);
        connections.add(connection);
        return connection;
    }

    private final class AlsaConnection implements MidiConnection {
        private final String id;
        private final MidiListener listener;
        @Nullable private final Input input;
        @Nullable private final Output output;
        private volatile boolean open = true;

        private AlsaConnection(String id, MidiListener listener, @Nullable Input input, @Nullable Output output) {
            this.id = id;
            this.listener = listener;
            this.input = input;
            this.output = output;
        }

        private synchronized boolean lost(AlsaPort port) {
            return open && (output != null ? output.lost(port) : input != null && input.lost(port));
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
            return output != null;
        }

        @Override
        public void send(MidiMessage message) {
            if (open && output != null) {
                output.send(MidiByteParser.encode(message));
            }
        }

        @Override
        public void sendSysex(byte[] data) {
            if (open && output != null) {
                output.send(data);
            }
        }

        @Override
        public synchronized void close() {
            if (!open) {
                return;
            }
            open = false;
            connections.remove(this);
            if (input != null) {
                input.close();
            }
            if (output != null) {
                output.close();
            }
        }
    }

    /** A sequencer client connected from the device, read by a thread of its own. */
    private final class Input {
        private final Pointer seq;
        private final Pointer decoder;
        private final MidiByteParser parser;
        private final MidiListener listener;
        private final Thread thread;
        private final int ownPort;
        private volatile boolean running = true;

        Input(AlsaPort port, MidiListener listener) {
            var alsa = AlsaSeq.INSTANCE;
            this.listener = listener;
            parser = new MidiByteParser(listener);
            seq = openSeq(AlsaSeq.SND_SEQ_OPEN_INPUT, AlsaSeq.SND_SEQ_NONBLOCK);
            ownPort = alsa.snd_seq_create_simple_port(seq, CLIENT_NAME + " in", AlsaSeq.CAP_WRITE | AlsaSeq.CAP_SUBS_WRITE, AlsaSeq.TYPE_MIDI_GENERIC | AlsaSeq.TYPE_APPLICATION);
            var connected = ownPort < 0 ? ownPort : alsa.snd_seq_connect_from(seq, ownPort, port.client(), port.port());
            if (connected < 0) {
                closeSeq(seq);
                throw new IllegalStateException("Cannot connect from MIDI device " + port.id() + ": error " + connected);
            }
            var dev = new PointerByReference();
            alsa.snd_midi_event_new(BUFFER_SIZE, dev);
            decoder = dev.getValue();
            alsa.snd_midi_event_no_status(decoder, 1);
            thread = new Thread(this::run, "pcpanel-midi-in-" + port.name());
            thread.setDaemon(true);
            thread.start();
        }

        private void run() {
            var alsa = AlsaSeq.INSTANCE;
            var count = alsa.snd_seq_poll_descriptors_count(seq, AlsaSeq.POLLIN);
            var fds = new Memory(8L * Math.max(1, count));
            alsa.snd_seq_poll_descriptors(seq, fds, count, AlsaSeq.POLLIN);
            var buffer = new byte[BUFFER_SIZE];
            var event = new PointerByReference();
            try {
                while (running) {
                    if (AlsaSeq.LibC.INSTANCE.poll(fds, count, POLL_TIMEOUT_MS) <= 0) {
                        continue;
                    }
                    int result;
                    while (running && (result = alsa.snd_seq_event_input(seq, event)) >= 0) {
                        var length = alsa.snd_midi_event_decode(decoder, buffer, buffer.length, event.getValue());
                        if (length > 0) {
                            parser.feed(buffer, 0, (int) length);
                        }
                        if (result == 0) {
                            break;
                        }
                    }
                }
            } catch (Throwable t) {
                log.error("MIDI input loop failed", t);
                listener.onError(t);
            } finally {
                alsa.snd_midi_event_free(decoder);
                closeSeq(seq);
            }
        }

        /** Whether the subscription to {@code port} was gone: ALSA refuses one that still exists. */
        boolean lost(AlsaPort port) {
            return AlsaSeq.INSTANCE.snd_seq_connect_from(seq, ownPort, port.client(), port.port()) >= 0;
        }

        void close() {
            running = false;
            try {
                thread.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** A sequencer client connected to the device; sends are serialized. */
    private final class Output {
        private final Pointer seq;
        private final Pointer encoder;
        private final int ownPort;
        private final Memory event = new Memory(AlsaSeq.EVENT_SIZE);
        private boolean closed;

        Output(AlsaPort port) {
            var alsa = AlsaSeq.INSTANCE;
            seq = openSeq(AlsaSeq.SND_SEQ_OPEN_OUTPUT, 0);
            ownPort = alsa.snd_seq_create_simple_port(seq, CLIENT_NAME + " out", AlsaSeq.CAP_READ | AlsaSeq.CAP_SUBS_READ, AlsaSeq.TYPE_MIDI_GENERIC | AlsaSeq.TYPE_APPLICATION);
            var connected = ownPort < 0 ? ownPort : alsa.snd_seq_connect_to(seq, ownPort, port.client(), port.port());
            if (connected < 0) {
                closeSeq(seq);
                throw new IllegalStateException("Cannot connect to MIDI device " + port.id() + ": error " + connected);
            }
            var dev = new PointerByReference();
            alsa.snd_midi_event_new(BUFFER_SIZE, dev);
            encoder = dev.getValue();
        }

        /** Whether the subscription to {@code port} was gone: ALSA refuses one that still exists. */
        synchronized boolean lost(AlsaPort port) {
            return !closed && AlsaSeq.INSTANCE.snd_seq_connect_to(seq, ownPort, port.client(), port.port()) >= 0;
        }

        synchronized void send(byte[] data) {
            if (closed) {
                return;
            }
            var alsa = AlsaSeq.INSTANCE;
            alsa.snd_midi_event_reset_encode(encoder);
            var offset = 0;
            while (offset < data.length) {
                event.clear();
                var chunk = Arrays.copyOfRange(data, offset, data.length);
                var used = alsa.snd_midi_event_encode(encoder, chunk, chunk.length, event);
                if (used <= 0) {
                    log.debug("MIDI send failed: encode returned {}", used);
                    return;
                }
                offset += (int) used;
                if ((event.getByte(AlsaSeq.EVENT_OFFSET_TYPE) & 0xFF) == AlsaSeq.EVENT_NONE) {
                    continue;
                }
                event.setByte(AlsaSeq.EVENT_OFFSET_QUEUE, (byte) AlsaSeq.QUEUE_DIRECT);
                event.setByte(AlsaSeq.EVENT_OFFSET_SOURCE_PORT, (byte) ownPort);
                event.setByte(AlsaSeq.EVENT_OFFSET_DEST_CLIENT, (byte) AlsaSeq.ADDRESS_SUBSCRIBERS);
                event.setByte(AlsaSeq.EVENT_OFFSET_DEST_PORT, (byte) AlsaSeq.ADDRESS_UNKNOWN);
                var result = alsa.snd_seq_event_output_direct(seq, event);
                if (result < 0) {
                    log.debug("MIDI send failed: error {}", result);
                    return;
                }
            }
        }

        synchronized void close() {
            if (closed) {
                return;
            }
            closed = true;
            AlsaSeq.INSTANCE.snd_midi_event_free(encoder);
            closeSeq(seq);
        }
    }
}
