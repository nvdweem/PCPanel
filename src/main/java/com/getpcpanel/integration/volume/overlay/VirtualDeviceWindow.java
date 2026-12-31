package com.getpcpanel.integration.volume.overlay;

import java.time.Duration;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Look;
import com.getpcpanel.integration.device.command.CommandShowVirtualDevice.Place;
import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Input;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Screen;

import lombok.extern.log4j.Log4j2;

/**
 * Shows one virtual device on the screen and hands on what the mouse does on it. The window, its picture and the hand belong
 * to a thread of their own, which sleeps while nothing shows. What the device does with it happens elsewhere, so a slow
 * action never holds up the mouse.
 */
@Log4j2
class VirtualDeviceWindow {
    /** At most this long between two pictures, for what changes without the mouse. */
    private static final int FRAME_MILLIS = 16;
    private static final float LEAST_SIZE = 0.4f;
    private static final float MOST_SIZE = 2;

    /** What the window shows and where to what is done on it goes. */
    interface Device {
        String serial();

        String name();

        MidiTemplate template();

        /** The function its drawing shows. */
        String function();

        /** What it looks like, with every fader and knob where {@code hand} says it stands, and what is held marked. */
        Look look(OverlayColors colors, VirtualDeviceHand hand);

        VirtualDeviceHand hand();

        /** Someone wants to set up this control. */
        void open(TemplateControl control);

        /** The window is gone: closed by the user, its time was up, or it could not be shown. */
        void closed();
    }

    /**
     * @param size    of its usual size, unless it was dragged to another one since this was asked for
     * @param visible how long it stays after it was last used; null for until it is closed
     */
    record Request(Device device, Place place, float size, @Nullable Duration visible, OverlayColors colors, String font) {
    }

    private final Supplier<PointerWindow> windows;
    private final VirtualDevicePlace places;
    /** What is to show; null for nothing. */
    @Nullable private volatile Request wanted;
    @Nullable private Thread thread;

    // The window's thread only.
    @Nullable private PointerWindow window;
    @Nullable private Request showing;
    @Nullable private VirtualDevicePicture picture;
    /** The screen it opened on. */
    @Nullable private Screen shownOn;
    private Rect at = new Rect(0, 0, 0, 0);
    private long usedAt;
    /** Where on the window the mouse holds it to drag it; null while it doesn't. */
    @Nullable private PointerWindow.Point grip;
    private boolean dragged;
    /** While its corner is dragged: how far beyond the mouse that corner is; null while it isn't. */
    @Nullable private PointerWindow.Point stretch;
    /** Where the corner is dragged to, until it is drawn that large. */
    @Nullable private PointerWindow.Point corner;
    /** The size it was asked for, dragged to or kept in; what shows can be smaller on a small screen. */
    private float size;
    private boolean closing;
    private boolean failed;

    VirtualDeviceWindow(Supplier<PointerWindow> windows, VirtualDevicePlace places) {
        this.windows = windows;
        this.places = places;
    }

    /** Shows this device, in place of another one. */
    synchronized void open(Request request) {
        wanted = request;
        if (thread == null) {
            thread = new Thread(this::run, "PCPanel virtual device");
            thread.setDaemon(true);
            thread.start();
        }
        LockSupport.unpark(thread);
    }

    void close() {
        wanted = null;
    }

    private void run() {
        while (true) {
            try {
                if (step()) {
                    continue;
                }
            } catch (Throwable t) { // NOSONAR - a window that fails is closed; it must never end the app or this thread
                failed(t);
                wanted = null;
                hide();
            }
            LockSupport.park(this);
        }
    }

    /** False when nothing shows, nor is to. */
    private boolean step() throws Exception {
        var due = wanted;
        if (due != showing) {
            hide();
            if (due == null || !show(due)) {
                return wanted != null;
            }
        }
        if (due == null) {
            return false;
        }
        for (var input : window.inputs(FRAME_MILLIS)) {
            happened(input);
        }
        if (corner != null && !closing) {
            resize(due);
        }
        if (closing || isOver(due)) {
            drop(due);
        } else if (wanted == due) {
            draw(due);
        }
        return true;
    }

    /** Nothing is to show any more, unless something else was asked for meanwhile. */
    private synchronized void drop(Request request) {
        if (wanted == request) {
            wanted = null;
        }
    }

    private boolean show(Request request) throws Exception {
        if (window == null) {
            window = windows.get();
        }
        if (!window.available()) {
            log.info("No way to show a virtual device on this desktop");
            drop(request);
            request.device.closed();
            return false;
        }
        var spot = places.spot(request.place, request.device.serial(), window);
        showing = request;
        size = places.size(request.device.serial(), request.size);
        shownOn = spot.screen();
        picture = picture(request, size, shownOn);
        at = spot.of(picture.width(), picture.height());
        closing = false;
        usedAt = System.nanoTime();
        draw(request);
        return true;
    }

    private static VirtualDevicePicture picture(Request request, float size, Screen screen) {
        var device = request.device;
        return new VirtualDevicePicture(device.name(), device.template(), request.colors, request.font, size, screen.scale(), screen.free());
    }

    /** Draws it as large as its corner is dragged to: in its own proportions, with the opposite corner in place and no further than the screen goes. */
    private void resize(Request request) throws Exception {
        var to = corner;
        corner = null;
        var screen = window.screenAt(new PointerWindow.Point(at.x() + at.width() / 2, at.y() + at.height() / 2)).orElse(shownOn);
        var free = screen.free();
        var next = VirtualDevicePicture.sizeFor(request.device.template(), request.colors, screen.scale(), free, to.x() - at.x(), to.y() - at.y(),
                Math.max(free.x() + free.width() - at.x(), at.width()), Math.max(free.y() + free.height() - at.y(), at.height()), LEAST_SIZE, MOST_SIZE);
        if (next == size) {
            return;
        }
        size = next;
        dragged = true;
        picture = picture(request, size, screen);
        at = new Rect(at.x(), at.y(), picture.width(), picture.height());
    }

    private void draw(Request request) throws Exception {
        var changed = picture.show(request.device.function(), request.device.look(request.colors, request.device.hand()));
        if (changed != null) {
            window.show(picture.pixels(), at, changed.top(), changed.count());
        }
    }

    /** Its time never runs out in someone's hands. */
    private boolean isOver(Request request) {
        if (grip != null || stretch != null || request.device.hand().held() != null) {
            usedAt = System.nanoTime();
        }
        return request.visible != null && System.nanoTime() - usedAt > request.visible.toNanos();
    }

    private void happened(Input input) throws Exception {
        var device = showing.device;
        var hand = device.hand();
        var x = input.x() - at.x();
        var y = input.y() - at.y();
        usedAt = System.nanoTime();
        switch (input.kind()) {
            case down -> {
                var hit = picture.at(x, y);
                if (hit.close()) {
                    closing = true;
                } else if (hit.stretch()) {
                    stretch = new PointerWindow.Point(at.x() + at.width() - input.x(), at.y() + at.height() - input.y());
                    dragged = false;
                } else if (hit.control() == null || hit.control().kind().outputOnly()) {
                    grip = new PointerWindow.Point(x, y);
                    dragged = false;
                } else {
                    hand.take(hit.control(), input.x(), input.y(), picture.unit(), picture.scale());
                }
            }
            case move -> {
                hand.move(input.x(), input.y());
                if (grip != null) {
                    at = new Rect(input.x() - grip.x(), input.y() - grip.y(), at.width(), at.height());
                    dragged = true;
                    window.move(at.x(), at.y());
                } else if (stretch != null) {
                    corner = new PointerWindow.Point(input.x() + stretch.x(), input.y() + stretch.y());
                }
            }
            case up -> {
                hand.letGo();
                settle();
            }
            case lost -> {
                hand.drop();
                settle();
            }
            case scroll -> {
                var control = picture.at(x, y).control();
                if (control != null) {
                    hand.scroll(control, input.notches());
                }
            }
            case menu -> {
                var control = picture.at(x, y).control();
                if (control != null) {
                    device.open(control);
                }
            }
        }
    }

    /** The window was put somewhere or given another size: it opens there again when that is asked for, and in that size. */
    private void settle() throws Exception {
        if (corner != null) {
            resize(showing);
        }
        if ((grip != null || stretch != null) && dragged) {
            places.keep(showing.device.serial(), at, size, showing.size);
        }
        grip = null;
        stretch = null;
    }

    private void hide() {
        var was = showing;
        if (was == null) {
            return;
        }
        try {
            settle();
        } catch (Exception e) {
            failed(e);
        }
        grip = null;
        stretch = null;
        corner = null;
        showing = null;
        picture = null;
        try {
            was.device.hand().drop();
            window.hide();
        } catch (Throwable t) { // NOSONAR - as above
            failed(t);
        }
        was.device.closed();
    }

    private void failed(Throwable t) {
        if (failed) {
            log.debug("The virtual device's window failed again", t);
        } else {
            failed = true;
            log.warn("The virtual device could not be shown", t);
        }
    }
}
