package com.getpcpanel.device.provider.midi.platform.linux;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;

/**
 * JNA binding of the ALSA sequencer ({@code libasound.so.2}) functions {@link AlsaMidiTransport} uses, plus libc's
 * {@code poll}. Pure downcalls: input is read with {@code poll} and {@code snd_seq_event_input}, so no JNA callback is
 * involved. Events are handled as raw {@code snd_seq_event_t} memory ({@link #EVENT_SIZE} bytes) that
 * {@code snd_midi_event_encode/decode} fill and read.
 *
 * <p>Must be {@code --initialize-at-run-time} in the native image (it calls {@code Native.load}) and listed in
 * proxy-config.json.
 */
public interface AlsaSeq extends Library {
    AlsaSeq INSTANCE = Native.load("asound", AlsaSeq.class);

    int SND_SEQ_OPEN_OUTPUT = 1;
    int SND_SEQ_OPEN_INPUT = 2;
    int SND_SEQ_OPEN_DUPLEX = 3;
    int SND_SEQ_NONBLOCK = 1;

    int CAP_READ = 1;
    int CAP_WRITE = 1 << 1;
    int CAP_SUBS_READ = 1 << 5;
    int CAP_SUBS_WRITE = 1 << 6;
    int CAP_NO_EXPORT = 1 << 7;
    int TYPE_MIDI_GENERIC = 1 << 1;
    int TYPE_HARDWARE = 1 << 16;
    int TYPE_SOFTWARE = 1 << 17;
    int TYPE_APPLICATION = 1 << 20;

    /** {@code sizeof(snd_seq_event_t)}. */
    int EVENT_SIZE = 28;
    int EVENT_OFFSET_TYPE = 0;
    int EVENT_OFFSET_QUEUE = 3;
    int EVENT_OFFSET_SOURCE_PORT = 13;
    int EVENT_OFFSET_DEST_CLIENT = 14;
    int EVENT_OFFSET_DEST_PORT = 15;
    int QUEUE_DIRECT = 253;
    int ADDRESS_UNKNOWN = 253;
    int ADDRESS_SUBSCRIBERS = 254;
    /** {@code SND_SEQ_EVENT_NONE}: the type of an event the encoder has not completed yet. */
    int EVENT_NONE = 255;

    int EAGAIN = 11;
    short POLLIN = 1;

    int snd_seq_open(PointerByReference handle, String name, int streams, int mode);

    int snd_seq_close(Pointer seq);

    int snd_seq_nonblock(Pointer seq, int nonblock);

    int snd_seq_set_client_name(Pointer seq, String name);

    int snd_seq_client_id(Pointer seq);

    int snd_seq_create_simple_port(Pointer seq, String name, int caps, int type);

    int snd_seq_delete_simple_port(Pointer seq, int port);

    int snd_seq_client_info_malloc(PointerByReference info);

    void snd_seq_client_info_free(Pointer info);

    void snd_seq_client_info_set_client(Pointer info, int client);

    int snd_seq_client_info_get_client(Pointer info);

    String snd_seq_client_info_get_name(Pointer info);

    int snd_seq_query_next_client(Pointer seq, Pointer info);

    int snd_seq_port_info_malloc(PointerByReference info);

    void snd_seq_port_info_free(Pointer info);

    void snd_seq_port_info_set_client(Pointer info, int client);

    void snd_seq_port_info_set_port(Pointer info, int port);

    int snd_seq_port_info_get_port(Pointer info);

    String snd_seq_port_info_get_name(Pointer info);

    int snd_seq_port_info_get_capability(Pointer info);

    int snd_seq_port_info_get_type(Pointer info);

    int snd_seq_query_next_port(Pointer seq, Pointer info);

    int snd_seq_connect_from(Pointer seq, int myPort, int srcClient, int srcPort);

    int snd_seq_connect_to(Pointer seq, int myPort, int destClient, int destPort);

    int snd_seq_event_input(Pointer seq, PointerByReference event);

    int snd_seq_event_output_direct(Pointer seq, Pointer event);

    int snd_seq_poll_descriptors_count(Pointer seq, short events);

    int snd_seq_poll_descriptors(Pointer seq, Pointer pfds, int space, short events);

    int snd_midi_event_new(long bufferSize, PointerByReference dev);

    void snd_midi_event_free(Pointer dev);

    void snd_midi_event_no_status(Pointer dev, int on);

    void snd_midi_event_reset_encode(Pointer dev);

    long snd_midi_event_encode(Pointer dev, byte[] buffer, long count, Pointer event);

    long snd_midi_event_decode(Pointer dev, byte[] buffer, long count, Pointer event);

    /** libc {@code poll}; each {@code struct pollfd} is 8 bytes (fd, events, revents). */
    interface LibC extends Library {
        LibC INSTANCE = Native.load("c", LibC.class);

        int poll(Pointer fds, long nfds, int timeoutMs);
    }
}
