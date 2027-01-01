package dev.niels.x11;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

/**
 * A window that shows a picture with transparency above all others, at a place of its choosing. No window manager
 * decorates, moves or focuses it (override-redirect), and it takes no clicks: its input area is empty, so they reach what
 * lies under it, unless it is to {@link #takePointer take the mouse}. Without a compositor the see-through parts show in their premultiplied color.
 */
public final class X11PictureWindow {
    private static final int BACK_PIXEL = 0x2;
    private static final int BORDER_PIXEL = 0x8;
    private static final int OVERRIDE_REDIRECT = 0x200;
    private static final int EVENT_MASK = 0x800;
    private static final int COLORMAP = 0x2000;
    private static final int EXPOSURE = 0x8000;
    private static final int MOUSE = 0x4 | 0x8 | 0x10 | 0x20 | 0x40; // a press, a release, coming, leaving and moving
    private static final int LEFT_BUTTON_HELD = 0x100;
    private static final int SHAPE_INPUT = 2;
    private static final int SHAPE_SUBTRACT = 3;
    private static final int PUT_IMAGE_HEADER = 24;

    private final X11Client client;
    private final int id;
    private final int gc;
    private final int shape;
    private int[] pixels = new int[0];
    private int width = 1;
    private int height = 1;
    private boolean shown;
    private int inputWidth;
    private int inputHeight;
    private volatile boolean exposed;
    private boolean takesPointer;
    private volatile Pointer pointer;
    private volatile boolean pressed;
    private volatile Consumer<MouseEvent> mouse;

    /**
     * What the mouse did.
     *
     * @param button   1 left, 2 middle, 3 right, 4 and 5 the wheel up and down; 0 for a move
     * @param pressed  whether the button went down, or up
     * @param x        where it was on the whole screen, as is {@code y}
     * @param leftHeld whether the left button was down just before this
     */
    public record MouseEvent(int button, boolean pressed, int x, int y, boolean leftHeld) {
    }

    /**
     * Where the mouse is on the window.
     *
     * @param clicked whether a button was pressed on it since the last time this was asked
     */
    public record Pointer(int x, int y, boolean clicked) {
    }

    X11PictureWindow(X11Client client, String name) throws X11Exception {
        this.client = client;
        shape = client.extension("SHAPE");
        if (shape == 0) {
            throw new X11Exception("the X server can't let clicks through a window");
        }
        var colormap = client.newId();
        client.send(X11Client.request(78, 0, 16).putInt(colormap).putInt(client.root()).putInt(client.alphaVisual()));

        id = client.newId();
        var create = X11Client.request(1, 32, 52);
        create.putInt(id).putInt(client.root()).putShort((short) 0).putShort((short) 0).putShort((short) width).putShort((short) height);
        create.putShort((short) 0).putShort((short) 1).putInt(client.alphaVisual());
        create.putInt(BACK_PIXEL | BORDER_PIXEL | OVERRIDE_REDIRECT | EVENT_MASK | COLORMAP);
        create.putInt(0).putInt(0).putInt(1).putInt(EXPOSURE | MOUSE).putInt(colormap);
        client.send(create);
        client.onEvent(id, this::happened);

        text(39, name); // WM_NAME
        text(67, name + '\0' + name + '\0'); // WM_CLASS
        inputArea(0, 0);

        gc = client.newId();
        client.send(X11Client.request(55, 0, 16).putInt(gc).putInt(id).putInt(0));
    }

    private void happened(ByteBuffer event) {
        var kind = event.get(0) & 0x7F;
        if (kind == X11Client.EXPOSE) {
            exposed = true;
        } else if (kind == X11Client.LEAVE) {
            pointer = null;
        } else {
            tell(kind, event);
            pressed |= kind == X11Client.BUTTON_PRESS;
            pointer = new Pointer(event.getShort(24), event.getShort(26), false);
        }
    }

    private void tell(int kind, ByteBuffer event) {
        var listener = mouse;
        if (listener != null && kind != X11Client.ENTER) {
            listener.accept(new MouseEvent(kind == X11Client.MOVE ? 0 : event.get(1) & 0xFF, kind == X11Client.BUTTON_PRESS, event.getShort(20), event.getShort(22),
                    (event.getShort(28) & LEFT_BUTTON_HELD) != 0));
        }
    }

    /**
     * Hands the listener all the mouse does on the window, while it {@link #takePointer takes the mouse}. A button that went down on it keeps
     * the mouse here until it is up again, wherever it goes. On the client's own thread.
     */
    public void onMouse(Consumer<MouseEvent> listener) {
        mouse = listener;
    }

    /** Whether the window takes the mouse, clicks included, from the next picture on, so that {@link #pointer} tells where it is. */
    public void takePointer(boolean takes) {
        takesPointer = takes;
    }

    /** Where the mouse is on the window; null when it is elsewhere, or not to be taken. */
    public Pointer pointer() {
        var at = pointer;
        if (at == null || !takesPointer) {
            return null;
        }
        var clicked = pressed;
        pressed = false;
        return new Pointer(at.x, at.y, clicked);
    }

    /** Replaces the area that takes the mouse by one of this size from the top left; none of it for 0. */
    private void inputArea(int width, int height) throws X11Exception {
        var none = width == 0;
        var request = X11Client.request(shape, 1, none ? 16 : 24).put((byte) 0).put((byte) SHAPE_INPUT).putShort((short) 0).putInt(id);
        if (!none) {
            request.position(16).putShort((short) 0).putShort((short) 0).putShort((short) width).putShort((short) height);
        }
        client.send(request);
        inputWidth = width;
        inputHeight = height;
        if (none) {
            pointer = null;
            pressed = false;
        }
    }

    private void text(int property, String value) throws X11Exception {
        var bytes = value.getBytes(StandardCharsets.ISO_8859_1);
        var request = X11Client.request(18, 0, 24 + X11Client.padded(bytes.length));
        request.putInt(id).putInt(property).putInt(31).putInt(8).putInt(bytes.length).put(bytes);
        client.send(request);
    }

    /**
     * Shows nothing at this place, but takes the mouse there, except in the {@code holes}: {@code x}, {@code y}, width and height of each, on the whole
     * screen. Where windows are see-through this catches clicks that are meant for windows of other programs.
     */
    public void cover(int x, int y, int width, int height, List<int[]> holes) throws X11Exception {
        if (!shown) {
            client.send(X11Client.request(12, 0, 32).putInt(id).putInt(0x1 | 0x2 | 0x4 | 0x8 | 0x40).putInt(x).putInt(y).putInt(width).putInt(height).putInt(0));
        }
        inputArea(width, height);
        if (!holes.isEmpty()) {
            var request = X11Client.request(shape, 1, 16 + 8 * holes.size()).put((byte) SHAPE_SUBTRACT).put((byte) SHAPE_INPUT).putShort((short) 0).putInt(id);
            request.position(16);
            for (var hole : holes) {
                request.putShort((short) (hole[0] - x)).putShort((short) (hole[1] - y)).putShort((short) hole[2]).putShort((short) hole[3]);
            }
            client.send(request);
        }
        if (!shown) {
            client.send(X11Client.request(8, 0, 8).putInt(id));
            shown = true;
        }
    }

    /** Shows {@code pixels} ({@code 0xAARRGGBB}, premultiplied, row by row) with its top left corner at {@code x}, {@code y}. */
    public void show(int[] pixels, int width, int height, int x, int y) throws X11Exception {
        this.pixels = pixels;
        this.width = width;
        this.height = height;
        // Place, size, and in front of the others.
        client.send(X11Client.request(12, 0, 32).putInt(id).putInt(0x1 | 0x2 | 0x4 | 0x8 | 0x40).putInt(x).putInt(y).putInt(width).putInt(height).putInt(0));
        if (inputWidth != (takesPointer ? width : 0) || inputHeight != (takesPointer ? height : 0)) {
            inputArea(takesPointer ? width : 0, takesPointer ? height : 0);
        }
        if (!shown) {
            client.send(X11Client.request(8, 0, 8).putInt(id));
            shown = true;
        }
        draw();
    }

    /** Shows what changed of the picture: {@code rows} of its rows from {@code top}. The window goes on showing {@code pixels}. */
    public void update(int[] pixels, int top, int rows) throws X11Exception {
        this.pixels = pixels;
        draw(top, rows);
    }

    /** Puts the window elsewhere, with what it shows. */
    public void move(int x, int y) throws X11Exception {
        client.send(X11Client.request(12, 0, 20).putInt(id).putInt(0x1 | 0x2).putInt(x).putInt(y));
    }

    /** Draws the picture again if the server lost it. */
    public void refresh() throws X11Exception {
        if (exposed && shown) {
            draw();
        }
    }

    private void draw() throws X11Exception {
        exposed = false;
        draw(0, height);
    }

    private void draw(int from, int howMany) throws X11Exception {
        var rows = Math.max(1, (client.maxRequestBytes() - PUT_IMAGE_HEADER) / (width * 4));
        for (var top = from; top < from + howMany; top += rows) {
            var count = Math.min(rows, from + howMany - top);
            var request = X11Client.request(72, 2, PUT_IMAGE_HEADER + width * count * 4);
            request.putInt(id).putInt(gc).putShort((short) width).putShort((short) count).putShort((short) 0).putShort((short) top);
            request.put((byte) 0).put((byte) 32).putShort((short) 0);
            request.asIntBuffer().put(pixels, top * width, width * count);
            client.send(request);
        }
    }

    public void hide() throws X11Exception {
        if (shown) {
            shown = false;
            pointer = null;
            pressed = false;
            client.send(X11Client.request(10, 0, 8).putInt(id));
        }
    }

    public void close() throws X11Exception {
        client.forget(id);
        client.send(X11Client.request(4, 0, 8).putInt(id));
    }
}
