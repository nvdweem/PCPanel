package dev.niels.x11;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** An X server as far as {@link X11Client} needs one: it lets in who has the key, and keeps the requests it gets. */
final class FakeXServer implements AutoCloseable {
    static final int ROOT = 0x111;
    static final int ALPHA_VISUAL = 0x222;
    static final int MAX_REQUEST_BYTES = 4096;
    private static final int SHAPE = 130;
    private static final int RANDR = 140;
    private static final int XKEYBOARD = 150;
    static final int FIRST_KEYCODE = 8;
    private static final int KEYSYMS_PER_KEYCODE = 2;
    private static final int FIRST_MONITOR_NAME = 1000;
    private static final int FIRST_ATOM = 70;

    final List<ByteBuffer> requests = new CopyOnWriteArrayList<>();
    private final ServerSocketChannel server;
    private final byte[] key;
    private final List<X11Monitor> monitors;
    /** The root window's properties, each an {@code int[]} or a text; an atom is the place in the list, counted from {@link #FIRST_ATOM}. */
    final Map<String, Object> properties = Collections.synchronizedMap(new LinkedHashMap<>());
    /** What each keycode gives, without and with Shift. */
    final Map<Integer, int[]> keysyms = Map.of(45, new int[] { 'k', 'K' }, 46, new int[] { 'l', 'L' });
    /** Keycodes another program has taken. */
    final List<Integer> taken = new CopyOnWriteArrayList<>();
    private volatile SocketChannel client;

    FakeXServer(Path socket, byte[] key, List<X11Monitor> monitors) throws IOException {
        this.key = key;
        this.monitors = monitors;
        server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
        server.bind(UnixDomainSocketAddress.of(socket));
        var thread = new Thread(this::serve, "fake-x-server");
        thread.setDaemon(true);
        thread.start();
    }

    private void serve() {
        while (server.isOpen()) {
            try (var accepted = server.accept(); var in = new DataInputStream(Channels.newInputStream(accepted))) {
                client = accepted;
                var hello = read(in, 12);
                read(in, X11Client.padded(hello.getShort(6)));
                var given = new byte[hello.getShort(8)];
                read(in, X11Client.padded(given.length)).get(given);
                if (!Arrays.equals(given, key)) {
                    send(X11Client.buffer(16).put((byte) 0).put((byte) 6).putInt(2, 0).putShort(6, (short) 2).put(8, "No key".getBytes()));
                    continue;
                }
                send(setup());
                for (var sequence = 1; ; sequence++) {
                    var head = read(in, 4);
                    var length = (head.getShort(2) & 0xFFFF) * 4;
                    var request = X11Client.buffer(length).put(head).put(read(in, length - 4)).rewind();
                    requests.add(request);
                    answer(request, sequence);
                }
            } catch (IOException e) {
                // the client left, or the test is over
            }
        }
    }

    private static ByteBuffer setup() {
        var body = X11Client.buffer(32 + 4 + 8 + 40 + 8 + 24 + 8 + 24);
        body.putInt(4, 0x200000).putInt(8, 0x1FFFFF).putShort(16, (short) 3).putShort(18, (short) (MAX_REQUEST_BYTES / 4));
        body.put(20, (byte) 1).put(21, (byte) 1).put(26, (byte) FIRST_KEYCODE).put(27, (byte) 255);
        var screen = 32 + 4 + 8;
        body.putInt(screen, ROOT).putShort(screen + 20, (short) 800).putShort(screen + 22, (short) 600).put(screen + 39, (byte) 2);
        depth(body, screen + 40, 24, 0x333);
        depth(body, screen + 72, 32, ALPHA_VISUAL);
        return X11Client.buffer(8 + body.capacity()).put((byte) 1).put((byte) 0).putShort((short) 11).putShort((short) 0).putShort((short) (body.capacity() / 4)).put(body);
    }

    static final int CONTROL_KEY = 37;
    /** The modifiers and mouse buttons, as a mask. */
    volatile int pointerState;
    volatile Set<Integer> keysDown = Set.of();

    private static void depth(ByteBuffer body, int at, int depth, int visual) {
        body.put(at, (byte) depth).putShort(at + 2, (short) 1).putInt(at + 8, visual).put(at + 12, (byte) 4);
    }

    private void answer(ByteBuffer request, int sequence) throws IOException {
        var code = request.get(0) & 0xFF;
        if (code == 98) { // QueryExtension
            var name = new byte[request.getShort(4)];
            request.get(8, name);
            var reply = reply(sequence, 0).put(8, (byte) 1);
            send(reply.put(9, (byte) Map.of("SHAPE", SHAPE, "XKEYBOARD", XKEYBOARD).getOrDefault(new String(name), RANDR).intValue()));
        } else if (code == 101) { // GetKeyboardMapping
            var count = request.get(5) & 0xFF;
            var reply = reply(sequence, count * KEYSYMS_PER_KEYCODE * 4).put(1, (byte) KEYSYMS_PER_KEYCODE);
            keysyms.forEach((keycode, values) -> {
                for (var i = 0; i < values.length; i++) {
                    reply.putInt(32 + ((keycode - FIRST_KEYCODE) * KEYSYMS_PER_KEYCODE + i) * 4, values[i]);
                }
            });
            send(reply);
        } else if (code == 33 && taken.contains(request.get(10) & 0xFF)) { // GrabKey
            send(X11Client.buffer(32).put(1, (byte) 10).putShort(2, (short) sequence));
        } else if (code == 119) { // GetModifierMapping
            send(reply(sequence, 8).put(1, (byte) 1).put(32 + 2, (byte) CONTROL_KEY));
        } else if (code == 38) { // QueryPointer
            send(reply(sequence, 0).putShort(24, (short) pointerState));
        } else if (code == 44) { // QueryKeymap
            var reply = reply(sequence, 8);
            keysDown.forEach(keycode -> reply.put(8 + keycode / 8, (byte) (reply.get(8 + keycode / 8) | 1 << keycode % 8)));
            send(reply);
        } else if (code == 43 || code == XKEYBOARD) {
            send(reply(sequence, 0));
        } else if (code == 16) { // InternAtom, of a name that exists
            var name = new byte[request.getShort(4)];
            request.get(8, name);
            var at = List.copyOf(properties.keySet()).indexOf(new String(name));
            send(reply(sequence, 0).putInt(8, at < 0 ? 0 : FIRST_ATOM + at));
        } else if (code == 17) { // GetAtomName, of a monitor
            var name = monitors.get(request.getInt(4) - FIRST_MONITOR_NAME).name().getBytes(StandardCharsets.ISO_8859_1);
            send(reply(sequence, X11Client.padded(name.length)).putShort(8, (short) name.length).put(32, name));
        } else if (code == 20) { // GetProperty
            var value = List.copyOf(properties.values()).get(request.getInt(8) - FIRST_ATOM);
            if (value instanceof String text) {
                var bytes = text.getBytes(StandardCharsets.ISO_8859_1);
                send(reply(sequence, X11Client.padded(bytes.length)).put(1, (byte) 8).putInt(8, 31).putInt(16, bytes.length).put(32, bytes));
                return;
            }
            var values = (int[]) value;
            var reply = reply(sequence, values.length * 4).put(1, (byte) (values.length == 0 ? 0 : 32)).putInt(8, 6).putInt(16, values.length);
            for (var i = 0; i < values.length; i++) {
                reply.putInt(32 + i * 4, values[i]);
            }
            send(reply);
        } else if (code == RANDR && request.get(1) == 0) {
            send(reply(sequence, 0));
        } else if (code == RANDR) {
            var reply = reply(sequence, monitors.size() * 28).putInt(12, monitors.size());
            for (var i = 0; i < monitors.size(); i++) {
                var monitor = monitors.get(i);
                var at = 32 + i * 28; // each with one output
                reply.putInt(at, FIRST_MONITOR_NAME + i).put(at + 4, (byte) (monitor.primary() ? 1 : 0)).putShort(at + 6, (short) 1).putShort(at + 8, (short) monitor.x()).putShort(at + 10, (short) monitor.y());
                reply.putShort(at + 12, (short) monitor.width()).putShort(at + 14, (short) monitor.height());
            }
            send(reply);
        }
    }

    private static ByteBuffer reply(int sequence, int extra) {
        return X11Client.buffer(32 + extra).put(0, (byte) 1).putShort(2, (short) sequence).putInt(4, extra / 4);
    }

    void expose(int window) throws IOException {
        send(X11Client.buffer(32).put(0, (byte) 12).putInt(4, window));
    }

    /** 2 a press, 3 a release, of a key another program would have got. */
    void key(int kind, int keycode, int state) throws IOException {
        send(X11Client.buffer(32).put(0, (byte) kind).put(1, (byte) keycode).putInt(12, ROOT).putShort(28, (short) state));
    }

    /** What the mouse does on a window: 4 a press, 6 moving, 7 coming, 8 leaving. */
    void mouse(int kind, int window, int x, int y) throws IOException {
        send(X11Client.buffer(32).put(0, (byte) kind).putInt(12, window).putShort(24, (short) x).putShort(26, (short) y));
    }

    /** A button of the mouse, or 0 as it moves, at a place on the whole screen. */
    void mouse(int kind, int window, int button, int x, int y, boolean leftHeld) throws IOException {
        send(X11Client.buffer(32).put(0, (byte) kind).put(1, (byte) button).putInt(12, window).putShort(20, (short) x).putShort(22, (short) y).putShort(28, (short) (leftHeld ? 0x100 : 0)));
    }

    List<ByteBuffer> requests(int code) {
        return requests.stream().filter(request -> (request.get(0) & 0xFF) == code).toList();
    }

    List<ByteBuffer> shapeRequests() {
        return requests(SHAPE);
    }

    private void send(ByteBuffer message) throws IOException {
        message.rewind();
        while (message.hasRemaining()) {
            client.write(message);
        }
    }

    private static ByteBuffer read(DataInputStream in, int length) throws IOException {
        var bytes = new byte[length];
        in.readFully(bytes);
        return X11Client.buffer(length).put(bytes).rewind();
    }

    void dropClient() throws IOException {
        client.close();
    }

    @Override
    public void close() throws IOException {
        server.close();
        if (client != null) {
            client.close();
        }
    }
}
