package com.getpcpanel.integration.volume.overlay;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Input;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Point;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.concurrent.AppThreads;
import com.getpcpanel.util.image.ArgbImage;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Shows a short list above the other windows, in the middle of the screen, to pick a row from with a control of a device or
 * with the mouse. It never takes the focus from the program someone works in. One at a time; it belongs to a thread of its own.
 */
@Log4j2
@ApplicationScoped
public class PickListOverlay {
    /** At most this long until a turn of the control shows. */
    private static final int FRAME_MILLIS = 16;

    /** @param highlight the row highlighted when it opens */
    public record Content(String title, String hint, List<Row> rows, int highlight) {
        public Content {
            rows = List.copyOf(rows);
            highlight = rows.isEmpty() ? -1 : Math.clamp(highlight, 0, rows.size() - 1);
        }
    }

    /**
     * @param detail a short note at the right ("Playing"), blank for none
     * @param marked whether the row is chosen already, which a check shows
     */
    public record Row(String label, String detail, boolean marked) {
    }

    /** What the mouse does in the list, or why there is none. Called on the list's thread; after the last three the list is gone. */
    public interface Listener {
        /** The mouse moved the highlight. */
        void highlighted(int index);

        void chosen(int index);

        /** Closed without a choice. */
        void cancelled();

        /** No list can be shown on this desktop. */
        void unavailable();
    }

    /** An open list. Its methods are for any thread. */
    public interface PickList {
        void highlight(int index);

        void icon(int row, ArgbImage image);

        /** Closes it; its listener hears nothing more. */
        void close();
    }

    @Inject SaveService save;
    Supplier<PointerWindow> windows = PointerWindow::ofThisSystem;
    private final ExecutorService thread = Executors.newSingleThreadExecutor(AppThreads.factory("PCPanel pick list", true));
    @Nullable private Shown shown;
    /** The list's thread only. */
    @Nullable private PointerWindow window;

    /** Shows a list, in place of the one that is open. */
    public synchronized PickList open(Content content, Listener listener) {
        if (shown != null) {
            shown.close();
        }
        var next = new Shown(content, listener);
        shown = next;
        thread.execute(next);
        return next;
    }

    @PreDestroy
    void stop() {
        synchronized (this) {
            if (shown != null) {
                shown.close();
            }
        }
        thread.shutdown();
    }

    private final class Shown implements PickList, Runnable {
        private final Content content;
        private final Listener listener;
        private final ArgbImage[] icons;
        // Under this object's lock.
        private int highlight;
        private boolean changed = true;
        private volatile boolean closed;

        // The list's thread only.
        private PickListPicture picture;
        private Rect at;
        /** The row the mouse button went down on, or -1. */
        private int pressed = -1;
        private boolean pressedClose;
        /** Where on the window the mouse holds it to drag it; null while it doesn't. */
        @Nullable private Point grip;
        /** What to tell once the window is gone. */
        @Nullable private Runnable answer;

        Shown(Content content, Listener listener) {
            this.content = content;
            this.listener = listener;
            icons = new ArgbImage[content.rows().size()];
            highlight = content.highlight();
        }

        @Override
        public synchronized void highlight(int index) {
            changed |= index != highlight;
            highlight = index;
        }

        @Override
        public synchronized void icon(int row, ArgbImage image) {
            icons[row] = image;
            changed = true;
        }

        @Override
        public void close() {
            closed = true;
        }

        @Override
        public void run() {
            if (closed) {
                return;
            }
            try {
                if (window == null) {
                    window = windows.get();
                    window.noticeClicksOutside();
                }
                if (!window.available()) {
                    log.info("No way to show a list on this desktop");
                    answer = listener::unavailable;
                } else {
                    show();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                answer = null;
            } catch (Exception | LinkageError e) {
                log.warn("The list could not be shown", e);
                answer = listener::unavailable;
            }
            if (answer != null && !closed) {
                answer.run();
            }
        }

        private void show() throws Exception {
            var settings = save.get();
            var screen = window.primaryScreen();
            picture = new PickListPicture(content, OverlayColors.ofControls(settings), StringUtils.defaultIfBlank(settings.getOverlayFontFamily(), "Segoe UI"),
                    settings.getOverlayWindowCornerRounding(), screen.scale(), screen.free());
            try {
                while (!closed && answer == null) {
                    draw(screen.free());
                    for (var input : window.inputs(FRAME_MILLIS)) {
                        if (answer == null) {
                            happened(input);
                        }
                    }
                }
            } finally {
                window.hide();
            }
        }

        private void draw(Rect free) throws Exception {
            int now;
            List<ArgbImage> images;
            synchronized (this) {
                if (!changed) {
                    return;
                }
                changed = false;
                now = highlight;
                images = Arrays.asList(icons.clone());
            }
            var drawn = picture.draw(now, images);
            if (at == null) {
                at = new Rect(free.x() + (free.width() - drawn.width()) / 2, free.y() + (free.height() - drawn.height()) / 2, drawn.width(), drawn.height());
            }
            window.show(drawn.pixels(), at, 0, drawn.height());
        }

        private void happened(Input input) throws Exception {
            var x = input.x() - at.x();
            var y = input.y() - at.y();
            switch (input.kind()) {
                case down -> {
                    pressed = picture.rowAt(x, y);
                    pressedClose = picture.isClose(x, y);
                    if (pressed >= 0) {
                        moveTo(pressed);
                    } else if (!pressedClose && picture.isHeader(y)) {
                        grip = new Point(x, y);
                    }
                }
                case move -> {
                    if (grip != null) {
                        at = new Rect(input.x() - grip.x(), input.y() - grip.y(), at.width(), at.height());
                        window.move(at.x(), at.y());
                    }
                }
                case up -> {
                    if (pressedClose && picture.isClose(x, y)) {
                        answer = listener::cancelled;
                    } else if (pressed >= 0 && pressed == picture.rowAt(x, y)) {
                        var row = pressed;
                        answer = () -> listener.chosen(row);
                    }
                    letGo();
                }
                case outside -> answer = listener::cancelled;
                case lost -> letGo();
                case scroll -> {
                    int from;
                    synchronized (this) {
                        from = highlight;
                    }
                    moveTo(Math.clamp(from - input.notches(), 0, content.rows().size() - 1));
                }
                case menu -> {
                }
            }
        }

        private void letGo() {
            pressed = -1;
            pressedClose = false;
            grip = null;
        }

        private void moveTo(int row) {
            highlight(row);
            listener.highlighted(row);
        }
    }
}
