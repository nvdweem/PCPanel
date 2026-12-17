package com.getpcpanel.picker;

import java.util.concurrent.atomic.AtomicInteger;

import javax.annotation.Nullable;

import com.sun.jna.Callback;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;

/**
 * The picker on Linux: a small GTK window with a list box, from the system's GTK 4, else GTK 3 (decided at run
 * time, like the app window). A click or Enter on a row chooses it, Esc or Cancel closes the window.
 *
 * <p>GTK runs on the thread that calls {@link #run}; commands from other threads reach it through {@code g_idle_add},
 * the one GLib call that may be made from any thread.
 */
final class GtkPicker implements PickerBackend {
    private static final String APP_ID = "com.getpcpanel.PCPanel";
    private static final int WIDTH = 380;
    private static final int MAX_LIST_HEIGHT = 420;
    private static final int ORIENTATION_HORIZONTAL = 0;
    private static final int ORIENTATION_VERTICAL = 1;
    private static final int SELECTION_SINGLE = 1;
    private static final int POLICY_AUTOMATIC = 1;
    private static final int POLICY_NEVER = 2;
    private static final int ALIGN_END = 2;
    private static final int ELLIPSIZE_END = 3;
    private static final int WIN_POS_CENTER = 1;
    private static final int KEY_ESCAPE = 0xff1b;
    private static final int NO_HIGHLIGHT = Integer.MIN_VALUE;

    /** A GTK signal handler with up to four arguments; the ones a signal doesn't pass are ignored. */
    public interface SignalProc extends Callback {
        int invoke(Pointer first, Pointer second, Pointer third, Pointer fourth);
    }

    /** A GLib {@code GSourceFunc}, as {@code g_idle_add} calls it. */
    public interface SourceProc extends Callback {
        int invoke(Pointer data);
    }

    private final AtomicInteger pendingHighlight = new AtomicInteger(NO_HIGHLIGHT);
    private volatile boolean closePending;
    private volatile boolean running;

    // Held so the callbacks stay alive while GTK may call them.
    private final SignalProc onDestroy = (a, b, c, d) -> quit();
    /** The window's own close button: reported here, and GTK goes on to destroy the window. */
    private final SignalProc onCloseRequest = (a, b, c, d) -> {
        reportCancel();
        return 0;
    };
    private final SignalProc onRowActivated = (box, row, c, d) -> rowActivated(row);
    private final SignalProc onRowSelected = (box, row, c, d) -> rowSelected(row);
    private final SignalProc onCancelClicked = (a, b, c, d) -> {
        cancel();
        return 0;
    };
    /** The window lost the focus (the user went elsewhere): that ends the picker like Esc does. */
    private final SignalProc onActiveChanged = (widget, b, c, d) -> {
        activeChanged();
        return 0;
    };
    private final SignalProc onKey4 = (controller, keyval, keycode, state) -> key((int) Pointer.nativeValue(keyval));
    private final SignalProc onKey3 = (widget, event, c, d) -> key3(event);
    private final SourceProc onCommands = data -> runCommands();

    // GTK thread only, once run has started.
    private int gtkMajor;
    private @Nullable NativeLibrary gtk;
    private @Nullable NativeLibrary gdk;
    private @Nullable NativeLibrary glib;
    private @Nullable NativeLibrary gobject;
    private @Nullable Pointer window;
    private @Nullable Pointer list;
    private @Nullable Pointer loop;
    private @Nullable PickerListener listener;
    private boolean selecting;
    private boolean finished;
    private boolean wasActive;

    @Override
    public int run(PickerModel model, PickerListener listener) {
        this.listener = listener;
        if (!loadToolkit()) {
            PickerMain.log("No GTK found (libgtk-4 or libgtk-3)");
            return PickerMain.EXIT_UNAVAILABLE;
        }
        call(glib, "g_set_prgname", APP_ID);
        if (gtkMajor == 4) {
            // GTK 4's GPU renderers clip the first glyph of each label at fractional scales, and setting one up costs
            // about 250 ms before the window shows; the software renderer draws this small window crisply at once.
            // An explicit GSK_RENDERER still wins.
            glib.getFunction("g_setenv").invokeInt(new Object[] { "GSK_RENDERER", "cairo", 0 });
        }
        var initialised = gtkMajor == 4
                ? gtk.getFunction("gtk_init_check").invokeInt(new Object[0])
                : gtk.getFunction("gtk_init_check").invokeInt(new Object[] { null, null });
        if (initialised == 0) {
            PickerMain.log("GTK could not open the display");
            return PickerMain.EXIT_UNAVAILABLE;
        }
        if (gtkMajor == 4) {
            loop = glib.getFunction("g_main_loop_new").invokePointer(new Object[] { null, 0 });
        }
        build(model);
        running = true;
        runCommands();
        if (closePending) {
            return 0; // Closed before it got going; there is no loop left to run.
        }
        if (loop != null) {
            call(glib, "g_main_loop_run", loop);
        } else {
            call(gtk, "gtk_main");
        }
        return 0;
    }

    private boolean loadToolkit() {
        var gtk4 = tryLoad("libgtk-4.so.1");
        if (gtk4 != null) {
            gtkMajor = 4;
            gtk = gtk4;
        } else {
            var gtk3 = tryLoad("libgtk-3.so.0");
            var gdk3 = tryLoad("libgdk-3.so.0");
            if (gtk3 == null || gdk3 == null) {
                return false;
            }
            gtkMajor = 3;
            gtk = gtk3;
            gdk = gdk3;
        }
        glib = NativeLibrary.getInstance("libglib-2.0.so.0");
        gobject = NativeLibrary.getInstance("libgobject-2.0.so.0");
        return true;
    }

    private static @Nullable NativeLibrary tryLoad(String soname) {
        try {
            return NativeLibrary.getInstance(soname);
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    private void build(PickerModel model) {
        window = gtkMajor == 4
                ? pointer(gtk, "gtk_window_new")
                : pointer(gtk, "gtk_window_new", 0); // GTK_WINDOW_TOPLEVEL
        call(gtk, "gtk_window_set_title", window, model.title());
        call(gtk, "gtk_window_set_default_size", window, WIDTH, -1);
        call(gtk, "gtk_window_set_resizable", window, 0);
        if (gtkMajor == 3) {
            call(gtk, "gtk_window_set_keep_above", window, 1);
            call(gtk, "gtk_window_set_position", window, WIN_POS_CENTER);
        }

        var content = pointer(gtk, "gtk_box_new", ORIENTATION_VERTICAL, 10);
        margins(content, 14);

        var hint = label(model.hint());
        call(gtk, gtkMajor == 4 ? "gtk_label_set_wrap" : "gtk_label_set_line_wrap", hint, 1);
        dim(hint);
        append(content, hint, false);

        var scrolled = gtkMajor == 4
                ? pointer(gtk, "gtk_scrolled_window_new")
                : pointer(gtk, "gtk_scrolled_window_new", null, null);
        call(gtk, "gtk_scrolled_window_set_policy", scrolled, POLICY_NEVER, POLICY_AUTOMATIC);
        call(gtk, "gtk_scrolled_window_set_propagate_natural_height", scrolled, 1);
        call(gtk, "gtk_scrolled_window_set_max_content_height", scrolled, MAX_LIST_HEIGHT);

        list = pointer(gtk, "gtk_list_box_new");
        call(gtk, "gtk_list_box_set_selection_mode", list, SELECTION_SINGLE);
        call(gtk, "gtk_list_box_set_activate_on_single_click", list, 1);
        if (gtkMajor == 4) {
            call(gtk, "gtk_widget_add_css_class", list, "rich-list");
        }
        for (var item : model.items()) {
            call(gtk, "gtk_list_box_insert", list, row(item), -1);
        }
        if (gtkMajor == 4) {
            call(gtk, "gtk_scrolled_window_set_child", scrolled, list);
        } else {
            call(gtk, "gtk_container_add", scrolled, list);
            // Keeps the highlighted row in view as it moves.
            call(gtk, "gtk_container_set_focus_vadjustment", list, pointer(gtk, "gtk_scrolled_window_get_vadjustment", scrolled));
        }
        append(content, scrolled, true);

        var cancel = pointer(gtk, "gtk_button_new_with_label", "Cancel");
        call(gtk, "gtk_widget_set_halign", cancel, ALIGN_END);
        append(content, cancel, false);

        if (gtkMajor == 4) {
            call(gtk, "gtk_window_set_child", window, content);
            var keys = pointer(gtk, "gtk_event_controller_key_new");
            connect(keys, "key-pressed", onKey4);
            call(gtk, "gtk_widget_add_controller", window, keys);
            connect(window, "close-request", onCloseRequest);
        } else {
            call(gtk, "gtk_container_add", window, content);
            connect(window, "key-press-event", onKey3);
            connect(window, "delete-event", onCloseRequest);
        }
        connect(window, "destroy", onDestroy);
        connect(window, "notify::is-active", onActiveChanged);
        connect(list, "row-activated", onRowActivated);
        connect(list, "row-selected", onRowSelected);
        connect(cancel, "clicked", onCancelClicked);

        select(model.highlight());
        call(gtk, gtkMajor == 4 ? "gtk_window_present" : "gtk_widget_show_all", window);
        if (gtkMajor == 3) {
            call(gtk, "gtk_window_present", window);
        }
        select(model.highlight()); // Focus only lands once the window shows.
    }

    /** One row: a check mark column, the label and its note. */
    private Pointer row(PickerModel.Item item) {
        var box = pointer(gtk, "gtk_box_new", ORIENTATION_HORIZONTAL, 8);
        margins(box, 6);
        var check = label(item.marked() ? "✓" : "");
        call(gtk, "gtk_label_set_width_chars", check, 2);
        append(box, check, false);
        var name = label(item.label());
        call(gtk, "gtk_label_set_ellipsize", name, ELLIPSIZE_END);
        call(gtk, "gtk_widget_set_hexpand", name, 1);
        append(box, name, true);
        if (!item.detail().isBlank()) {
            var detail = label(item.detail());
            dim(detail);
            append(box, detail, false);
        }
        return box;
    }

    private Pointer label(String text) {
        var label = pointer(gtk, "gtk_label_new", text);
        call(gtk, "gtk_label_set_xalign", label, 0f);
        return label;
    }

    private void dim(Pointer widget) {
        if (gtkMajor == 4) {
            call(gtk, "gtk_widget_add_css_class", widget, "dim-label");
        } else {
            call(gtk, "gtk_style_context_add_class", pointer(gtk, "gtk_widget_get_style_context", widget), "dim-label");
        }
    }

    private void margins(Pointer widget, int margin) {
        for (var side : new String[] { "top", "bottom", "start", "end" }) {
            call(gtk, "gtk_widget_set_margin_" + side, widget, margin);
        }
    }

    private void append(Pointer box, Pointer child, boolean expand) {
        if (gtkMajor == 4) {
            call(gtk, "gtk_box_append", box, child);
            if (expand) {
                call(gtk, "gtk_widget_set_vexpand", child, 1);
            }
        } else {
            call(gtk, "gtk_box_pack_start", box, child, expand ? 1 : 0, 1, 0);
        }
    }

    @Override
    public void highlight(int index) {
        pendingHighlight.set(index);
        wake();
    }

    @Override
    public void close() {
        closePending = true;
        wake();
    }

    private void wake() {
        var lib = glib;
        if (running && lib != null) {
            lib.getFunction("g_idle_add").invokeInt(new Object[] { onCommands, null });
        }
    }

    private int runCommands() {
        if (window == null) {
            return 0;
        }
        if (closePending) {
            finished = true;
            destroy();
            return 0; // G_SOURCE_REMOVE
        }
        var index = pendingHighlight.getAndSet(NO_HIGHLIGHT);
        if (index != NO_HIGHLIGHT) {
            select(index);
        }
        return 0;
    }

    private void select(int index) {
        var row = index < 0 ? null : pointer(gtk, "gtk_list_box_get_row_at_index", list, index);
        if (row == null) {
            return;
        }
        selecting = true;
        try {
            call(gtk, "gtk_list_box_select_row", list, row);
            call(gtk, "gtk_widget_grab_focus", row);
        } finally {
            selecting = false;
        }
    }

    private int rowActivated(Pointer row) {
        if (!finished && row != null && listener != null) {
            finished = true;
            listener.chosen(gtk.getFunction("gtk_list_box_row_get_index").invokeInt(new Object[] { row }));
            destroy();
        }
        return 0;
    }

    private int rowSelected(@Nullable Pointer row) {
        if (!selecting && !finished && row != null && listener != null) {
            listener.highlighted(gtk.getFunction("gtk_list_box_row_get_index").invokeInt(new Object[] { row }));
        }
        return 0;
    }

    private int key(int keyval) {
        if (keyval == KEY_ESCAPE) {
            cancel();
            return 1;
        }
        return 0;
    }

    private int key3(Pointer event) {
        var keyval = new IntByReference();
        if (gdk.getFunction("gdk_event_get_keyval").invokeInt(new Object[] { event, keyval }) != 0) {
            return key(keyval.getValue());
        }
        return 0;
    }

    /** Cancels once the window, having had the focus, loses it; a window that never got it stays. */
    private void activeChanged() {
        if (window == null) {
            return;
        }
        var active = gtk.getFunction("gtk_window_is_active").invokeInt(new Object[] { window }) != 0;
        if (active) {
            wasActive = true;
        } else if (wasActive) {
            cancel();
        }
    }

    private void cancel() {
        if (reportCancel()) {
            destroy();
        }
    }

    private boolean reportCancel() {
        if (finished || listener == null) {
            return false;
        }
        finished = true;
        listener.cancelled();
        return true;
    }

    private void destroy() {
        if (window != null) {
            call(gtk, gtkMajor == 4 ? "gtk_window_destroy" : "gtk_widget_destroy", window);
            window = null;
        }
    }

    private int quit() {
        running = false;
        window = null;
        reportCancel();
        if (loop != null) {
            call(glib, "g_main_loop_quit", loop);
        } else {
            call(gtk, "gtk_main_quit");
        }
        return 0;
    }

    private void connect(Pointer instance, String signal, Callback handler) {
        gobject.getFunction("g_signal_connect_data").invokeLong(new Object[] { instance, signal, handler, null, null, 0 });
    }

    private static Pointer pointer(NativeLibrary library, String function, Object... args) {
        return library.getFunction(function).invokePointer(args);
    }

    private static void call(NativeLibrary library, String function, Object... args) {
        library.getFunction(function).invokeVoid(args);
    }
}
