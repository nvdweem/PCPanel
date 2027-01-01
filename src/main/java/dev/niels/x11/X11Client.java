package dev.niels.x11;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * A client of the X server on this computer, speaking the X11 protocol on its Unix socket: enough to show pictures in
 * windows of its own ({@link X11PictureWindow}) and to take keys ({@link X11KeyGrabs}). It needs no Xlib, whose default error handlers end the process.
 *
 * <p>Requests may come from any thread; the server's answers are read on a daemon thread of the client's own.
 */
public final class X11Client implements AutoCloseable {
    private static final Pattern LOCAL_DISPLAY = Pattern.compile("(?:unix/?)?:(\\d+)(?:\\.\\d+)?");
    private static final int TRUE_COLOR = 4;
    private static final int CARDINAL = 6;
    private static final int STRING = 31;
    private static final int MAX_NUMBERS = 1024;
    private static final int MAX_TEXT = 1 << 16;
    private static final Pattern DPI = Pattern.compile("^Xft\\.dpi:\\s*(\\d+(?:\\.\\d+)?)\\s*$", Pattern.MULTILINE);
    private static final float UNSCALED_DPI = 96;
    static final int KEY_PRESS = 2;
    static final int KEY_RELEASE = 3;
    static final int BUTTON_PRESS = 4;
    static final int MOVE = 6;
    static final int ENTER = 7;
    static final int LEAVE = 8;
    static final int EXPOSE = 12;
    private static final int GENERIC_EVENT = 35;

    private final SocketChannel channel;
    private final Duration timeout;
    private final Map<Integer, CompletableFuture<ByteBuffer>> waiting = new ConcurrentHashMap<>();
    private final Map<Integer, Consumer<ByteBuffer>> events = new ConcurrentHashMap<>();
    private int sequence;
    private int nextId;
    private volatile boolean closed;

    private int idBase;
    private int idMask;
    private int maxRequestBytes;
    private int root;
    private int rootWidth;
    private int rootHeight;
    private int alphaVisual;
    private int firstKeycode;
    private int lastKeycode;

    private X11Client(SocketChannel channel, Duration timeout) {
        this.channel = channel;
        this.timeout = timeout;
    }

    /** Whether {@code display} ({@code $DISPLAY}) names a server on this computer, such as {@code :0}. */
    public static boolean isLocal(String display) {
        return display != null && LOCAL_DISPLAY.matcher(display.strip()).matches();
    }

    /** Connects to the server that {@code $DISPLAY} names, with the user's key to it. */
    public static X11Client connect(Duration timeout) throws X11Exception {
        var display = System.getenv("DISPLAY");
        var local = display == null ? null : LOCAL_DISPLAY.matcher(display.strip());
        if (local == null || !local.matches()) {
            throw new X11Exception("no X server on this computer (DISPLAY=" + display + ")");
        }
        var number = Integer.parseInt(local.group(1));
        var cookies = new ArrayList<>(XAuthority.cookies(XAuthority.file(System.getenv("XAUTHORITY"), System.getProperty("user.home")), number));
        cookies.add(new byte[0]); // a server that lets this user in without a key
        return connect(Path.of("/tmp/.X11-unix/X" + number), cookies, timeout);
    }

    static X11Client connect(Path socket, List<byte[]> cookies, Duration timeout) throws X11Exception {
        X11Exception refused = null;
        for (var cookie : cookies) {
            SocketChannel channel = null;
            try {
                channel = SocketChannel.open(StandardProtocolFamily.UNIX);
                channel.connect(UnixDomainSocketAddress.of(socket));
                var client = new X11Client(channel, timeout);
                client.start(cookie);
                return client;
            } catch (IOException | RuntimeException e) {
                closeQuietly(channel);
                refused = e instanceof X11Exception x ? x : new X11Exception("no connection to " + socket + ": " + e.getMessage(), e);
            }
        }
        throw refused == null ? new X11Exception("no key to try") : refused;
    }

    private void start(byte[] cookie) throws IOException {
        var name = cookie.length == 0 ? new byte[0] : XAuthority.COOKIE.getBytes(StandardCharsets.ISO_8859_1);
        var hello = buffer(12 + padded(name.length) + padded(cookie.length));
        hello.put((byte) 'l').put((byte) 0).putShort((short) 11).putShort((short) 0);
        hello.putShort((short) name.length).putShort((short) cookie.length).putShort((short) 0);
        hello.put(name).position(12 + padded(name.length)).put(cookie);
        write(hello);

        // Read on the reader's thread, so a server that never answers can't hold the caller.
        var setup = new CompletableFuture<ByteBuffer>();
        var reader = new Thread(() -> read(setup), "x11-client");
        reader.setDaemon(true);
        reader.start();
        readSetup(await(setup, "the connection"));
    }

    private void readSetup(ByteBuffer setup) throws X11Exception {
        idBase = setup.getInt(4);
        idMask = setup.getInt(8);
        maxRequestBytes = (setup.getShort(18) & 0xFFFF) * 4;
        firstKeycode = setup.get(26) & 0xFF;
        lastKeycode = setup.get(27) & 0xFF;
        var at = 32 + padded(setup.getShort(16) & 0xFFFF) + 8 * (setup.get(21) & 0xFF);
        // The first screen; servers have had just one since monitors share it.
        root = setup.getInt(at);
        rootWidth = setup.getShort(at + 20) & 0xFFFF;
        rootHeight = setup.getShort(at + 22) & 0xFFFF;
        var depths = setup.get(at + 39) & 0xFF;
        at += 40;
        for (var i = 0; i < depths; i++) {
            var depth = setup.get(at) & 0xFF;
            var visuals = setup.getShort(at + 2) & 0xFFFF;
            at += 8;
            for (var v = 0; v < visuals; v++, at += 24) {
                if (depth == 32 && alphaVisual == 0 && setup.get(at + 4) == TRUE_COLOR) {
                    alphaVisual = setup.getInt(at);
                }
            }
        }
        if (alphaVisual == 0) {
            throw new X11Exception("the X server has no windows with transparency");
        }
    }

    private void read(CompletableFuture<ByteBuffer> setup) {
        try (var in = new DataInputStream(Channels.newInputStream(channel))) {
            var head = read(in, 8);
            var body = read(in, (head.getShort(6) & 0xFFFF) * 4);
            if (head.get(0) != 1) {
                var reason = new byte[Math.min(head.get(1) & 0xFF, body.capacity())];
                body.get(reason);
                throw new X11Exception("the X server refused the connection: " + new String(reason, StandardCharsets.ISO_8859_1).strip());
            }
            setup.complete(body);
            while (true) {
                message(in);
            }
        } catch (IOException | RuntimeException e) {
            closed = true;
            var gone = e instanceof X11Exception x ? x : new X11Exception("the X server closed the connection", e);
            setup.completeExceptionally(gone);
            waiting.values().forEach(answer -> answer.completeExceptionally(gone));
            closeQuietly(channel);
        }
    }

    private void message(InputStream in) throws IOException {
        var head = read(in, 32);
        var kind = head.get(0) & 0x7F;
        if (kind == 0 || kind == 1) {
            var answer = waiting.remove(head.getShort(2) & 0xFFFF);
            var whole = head;
            if (kind == 1) {
                var more = read(in, head.getInt(4) * 4);
                whole = buffer(32 + more.capacity()).put(head).put(more);
            }
            if (answer == null) {
                return; // an error about a request nobody waits for, such as one to a window that is gone
            }
            if (kind == 1) {
                answer.complete(whole);
            } else {
                answer.completeExceptionally(new X11Exception("the X server answered with error " + (head.get(1) & 0xFF)));
            }
        } else if (kind == GENERIC_EVENT) {
            read(in, head.getInt(4) * 4);
        } else if (kind == EXPOSE || kind >= KEY_PRESS && kind <= LEAVE) {
            var listener = events.get(head.getInt(kind == EXPOSE ? 4 : 12));
            if (listener != null) {
                listener.accept(head);
            }
        }
    }

    private static ByteBuffer read(InputStream in, int length) throws IOException {
        var bytes = in.readNBytes(length);
        if (bytes.length < length) {
            throw new EOFException();
        }
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** False once the server has gone or this was closed; it never comes back. */
    public boolean isOpen() {
        return !closed;
    }

    /** The monitors; the whole screen as one when the server can't tell. */
    public List<X11Monitor> monitors() throws X11Exception {
        var randr = extension("RANDR");
        if (randr != 0) {
            var version = request(randr, 0, 12);
            version.putInt(1).putInt(5);
            ask(version, "the RandR version");
            var request = request(randr, 42, 12);
            request.putInt(root).put((byte) 1);
            var answer = ask(request, "the monitors");
            var found = new ArrayList<X11Monitor>();
            var at = 32;
            for (var i = answer.getInt(12); i > 0; i--) {
                found.add(new X11Monitor(atomName(answer.getInt(at)), answer.getShort(at + 8), answer.getShort(at + 10), answer.getShort(at + 12) & 0xFFFF, answer.getShort(at + 14) & 0xFFFF,
                        answer.get(at + 4) != 0));
                at += 24 + 4 * (answer.getShort(at + 6) & 0xFFFF);
            }
            if (!found.isEmpty()) {
                return found;
            }
        }
        return List.of(new X11Monitor("", 0, 0, rootWidth, rootHeight, true));
    }

    /** The part of a monitor that panels and docks leave free, as the window manager tells; all of it when it doesn't. */
    public X11Monitor freeOfPanels(X11Monitor monitor) throws X11Exception {
        var current = numbers("_NET_CURRENT_DESKTOP");
        var desktop = current.length == 0 ? 0 : current[0];
        var areas = numbers("_GTK_WORKAREAS_D" + desktop); // GNOME: one of each monitor
        if (areas.length < 4) {
            var all = numbers("_NET_WORKAREA"); // one of each desktop, over all monitors together
            var from = desktop >= 0 && desktop < all.length / 4 ? desktop * 4 : 0;
            areas = Arrays.copyOfRange(all, from, Math.min(from + 4, all.length));
        }
        var best = monitor;
        var bestSize = 0L;
        for (var i = 0; i + 4 <= areas.length; i += 4) {
            var x = Math.max(monitor.x(), areas[i]);
            var y = Math.max(monitor.y(), areas[i + 1]);
            var width = Math.min(monitor.x() + monitor.width(), areas[i] + areas[i + 2]) - x;
            var height = Math.min(monitor.y() + monitor.height(), areas[i + 1] + areas[i + 3]) - y;
            if (width > 0 && height > 0 && (long) width * height > bestSize) {
                best = new X11Monitor(monitor.name(), x, y, width, height, monitor.primary());
                bestSize = (long) width * height;
            }
        }
        return best;
    }

    /** Where the mouse is on the whole screen, as x and y. On Wayland the server only knows it while it is over a window of X. */
    public int[] mouse() throws X11Exception {
        var answer = ask(request(38, 0, 8).putInt(root), "the mouse");
        return new int[] { answer.getShort(16), answer.getShort(18), answer.getShort(24) >> 8 & 0x7 };
    }

    /** How many pixels the desktop has programs draw for each unit, as it tells through {@code Xft.dpi}: 1.25 at 125%, 1 when it doesn't tell. */
    public float scale() throws X11Exception {
        var dpi = DPI.matcher(text("RESOURCE_MANAGER"));
        return dpi.find() ? Math.clamp(Float.parseFloat(dpi.group(1)) / UNSCALED_DPI, 1, 4) : 1;
    }

    private String atomName(int atom) throws X11Exception {
        var answer = ask(request(17, 0, 8).putInt(atom), "a name");
        var name = new byte[answer.getShort(8) & 0xFFFF];
        answer.get(32, name);
        return new String(name, StandardCharsets.ISO_8859_1);
    }

    /** The numbers a property of the root window holds; none without it. */
    private int[] numbers(String property) throws X11Exception {
        var answer = property(property, CARDINAL, MAX_NUMBERS);
        var numbers = new int[answer != null && answer.get(1) == 32 ? answer.getInt(16) : 0];
        for (var i = 0; i < numbers.length; i++) {
            numbers[i] = answer.getInt(32 + i * 4);
        }
        return numbers;
    }

    /** The text a property of the root window holds; empty without it. */
    private String text(String property) throws X11Exception {
        var answer = property(property, STRING, MAX_TEXT / 4);
        var text = new byte[answer != null && answer.get(1) == 8 ? answer.getInt(16) : 0];
        if (text.length > 0) {
            answer.get(32, text);
        }
        return new String(text, StandardCharsets.ISO_8859_1);
    }

    /** The server's answer about a property of the root window; null when no program ever named it. */
    private ByteBuffer property(String property, int type, int maxWords) throws X11Exception {
        var name = property.getBytes(StandardCharsets.ISO_8859_1);
        var atom = ask(request(16, 1, 8 + padded(name.length)).putShort((short) name.length).putShort((short) 0).put(name), property).getInt(8);
        return atom == 0 ? null : ask(request(20, 0, 24).putInt(root).putInt(atom).putInt(type).putInt(0).putInt(maxWords), property);
    }

    /** A window for pictures; see {@link X11PictureWindow}. */
    public X11PictureWindow createPictureWindow(String name) throws X11Exception {
        return new X11PictureWindow(this, name);
    }

    /** Keys to take from other programs, reported to {@code listener}; one per client. */
    public X11KeyGrabs keyGrabs(X11KeyGrabs.Listener listener) throws X11Exception {
        return new X11KeyGrabs(this, firstKeycode, lastKeycode, listener);
    }

    /** What the keyboard is doing now. */
    public X11KeyState keyState() throws X11Exception {
        return new X11KeyState(this);
    }

    /** The first request code of an extension, 0 without it. */
    int extension(String name) throws X11Exception {
        var bytes = name.getBytes(StandardCharsets.ISO_8859_1);
        var request = request(98, 0, 8 + padded(bytes.length));
        request.putShort((short) bytes.length).putShort((short) 0).put(bytes);
        var answer = ask(request, name);
        return answer.get(8) == 0 ? 0 : answer.get(9) & 0xFF;
    }

    int root() {
        return root;
    }

    int alphaVisual() {
        return alphaVisual;
    }

    int maxRequestBytes() {
        return maxRequestBytes;
    }

    synchronized int newId() {
        return idBase | nextId++ & idMask;
    }

    /** Hands the listener what happens to a window: {@link #EXPOSE} and what the mouse does on it, as the server sends it. On the reader's thread. */
    void onEvent(int window, Consumer<ByteBuffer> listener) {
        events.put(window, listener);
    }

    void forget(int window) {
        events.remove(window);
    }

    /** A request of {@code length} bytes, a multiple of 4, with its header filled in. */
    static ByteBuffer request(int code, int detail, int length) {
        return buffer(length).put((byte) code).put((byte) detail).putShort((short) (length / 4));
    }

    void send(ByteBuffer request) throws X11Exception {
        send(request, null);
    }

    /** Sends a request that has no answer, and tells whether the server did it. */
    boolean accepts(ByteBuffer request) throws X11Exception {
        var refusal = new CompletableFuture<ByteBuffer>();
        var number = send(request, refusal);
        ask(request(43, 0, 4), "the last request"); // GetInputFocus: once it is answered, everything before it is done
        waiting.remove(number);
        return !refusal.isDone();
    }

    ByteBuffer ask(ByteBuffer request, String what) throws X11Exception {
        var answer = new CompletableFuture<ByteBuffer>();
        send(request, answer);
        return await(answer, what);
    }

    private synchronized int send(ByteBuffer request, CompletableFuture<ByteBuffer> answer) throws X11Exception {
        sequence = sequence + 1 & 0xFFFF;
        if (answer != null) {
            waiting.put(sequence, answer);
        }
        if (closed) {
            waiting.remove(sequence);
            throw new X11Exception("the connection to the X server is closed");
        }
        try {
            write(request);
            return sequence;
        } catch (IOException e) {
            close();
            throw new X11Exception("the X server went away", e);
        }
    }

    private void write(ByteBuffer request) throws IOException {
        request.rewind();
        while (request.hasRemaining()) {
            channel.write(request);
        }
    }

    private ByteBuffer await(CompletableFuture<ByteBuffer> answer, String what) throws X11Exception {
        try {
            return answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            close();
            throw e.getCause() instanceof X11Exception x ? x : new X11Exception("no answer about " + what, e.getCause());
        } catch (TimeoutException e) {
            close();
            throw new X11Exception("the X server did not answer about " + what + " in time");
        } catch (InterruptedException e) {
            close();
            Thread.currentThread().interrupt();
            throw new X11Exception("interrupted while asking the X server about " + what);
        }
    }

    static ByteBuffer buffer(int length) {
        return ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
    }

    static int padded(int length) {
        return length + 3 & ~3;
    }

    private static void closeQuietly(SocketChannel channel) {
        if (channel != null) {
            try {
                channel.close();
            } catch (IOException e) {
                // gone already
            }
        }
    }

    /** Ends the connection; the server removes the windows that were made on it. */
    @Override
    public void close() {
        closed = true;
        closeQuietly(channel);
    }
}
