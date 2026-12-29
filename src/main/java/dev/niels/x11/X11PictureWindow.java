package dev.niels.x11;

import java.nio.charset.StandardCharsets;

/**
 * A window that shows a picture with transparency above all others, at a place of its choosing. No window manager
 * decorates, moves or focuses it (override-redirect), and it takes no clicks: its input area is empty, so they reach what
 * lies under it. Without a compositor the see-through parts show in their premultiplied color.
 */
public final class X11PictureWindow {
    private static final int BACK_PIXEL = 0x2;
    private static final int BORDER_PIXEL = 0x8;
    private static final int OVERRIDE_REDIRECT = 0x200;
    private static final int EVENT_MASK = 0x800;
    private static final int COLORMAP = 0x2000;
    private static final int EXPOSURE = 0x8000;
    private static final int SHAPE_INPUT = 2;
    private static final int PUT_IMAGE_HEADER = 24;

    private final X11Client client;
    private final int id;
    private final int gc;
    private int[] pixels = new int[0];
    private int width = 1;
    private int height = 1;
    private boolean shown;
    private volatile boolean exposed;

    X11PictureWindow(X11Client client, String name) throws X11Exception {
        this.client = client;
        var shape = client.extension("SHAPE");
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
        create.putInt(0).putInt(0).putInt(1).putInt(EXPOSURE).putInt(colormap);
        client.send(create);
        client.onExpose(id, () -> exposed = true);

        text(39, name); // WM_NAME
        text(67, name + '\0' + name + '\0'); // WM_CLASS
        // Replaces the input area by one of no rectangles.
        client.send(X11Client.request(shape, 1, 16).put((byte) 0).put((byte) SHAPE_INPUT).putShort((short) 0).putInt(id));

        gc = client.newId();
        client.send(X11Client.request(55, 0, 16).putInt(gc).putInt(id).putInt(0));
    }

    private void text(int property, String value) throws X11Exception {
        var bytes = value.getBytes(StandardCharsets.ISO_8859_1);
        var request = X11Client.request(18, 0, 24 + X11Client.padded(bytes.length));
        request.putInt(id).putInt(property).putInt(31).putInt(8).putInt(bytes.length).put(bytes);
        client.send(request);
    }

    /** Shows {@code pixels} ({@code 0xAARRGGBB}, premultiplied, row by row) with its top left corner at {@code x}, {@code y}. */
    public void show(int[] pixels, int width, int height, int x, int y) throws X11Exception {
        this.pixels = pixels;
        this.width = width;
        this.height = height;
        // Place, size, and in front of the others.
        client.send(X11Client.request(12, 0, 32).putInt(id).putInt(0x1 | 0x2 | 0x4 | 0x8 | 0x40).putInt(x).putInt(y).putInt(width).putInt(height).putInt(0));
        if (!shown) {
            client.send(X11Client.request(8, 0, 8).putInt(id));
            shown = true;
        }
        draw();
    }

    /** Draws the picture again if the server lost it. */
    public void refresh() throws X11Exception {
        if (exposed && shown) {
            draw();
        }
    }

    private void draw() throws X11Exception {
        exposed = false;
        var rows = Math.max(1, (client.maxRequestBytes() - PUT_IMAGE_HEADER) / (width * 4));
        for (var top = 0; top < height; top += rows) {
            var count = Math.min(rows, height - top);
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
            client.send(X11Client.request(10, 0, 8).putInt(id));
        }
    }

    public void close() throws X11Exception {
        client.forget(id);
        client.send(X11Client.request(4, 0, 8).putInt(id));
    }
}
