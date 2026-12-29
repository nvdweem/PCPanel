package com.getpcpanel.picker;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.annotation.Nullable;

import com.getpcpanel.util.tray.mac.MacMainThread;
import com.sun.jna.Callback;
import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;

/**
 * The picker on macOS: a small floating AppKit window with one push button per row, a line of help above them and a
 * Cancel button, built from stock controls laid out by a stack view. The highlighted row is the window's default
 * button (Return chooses it), a click chooses any row, Esc cancels.
 *
 * <p>AppKit runs on the process's first thread, so {@link #run} does its work there ({@link MacMainThread#hold}). The window is driven
 * by its own short event loop, which also picks up the commands other threads leave in fields.
 *
 * <p>Every call goes through {@code objc_msgSend} with pointer, integer and floating-point arguments only, so no
 * structure ever passes by value.
 */
final class MacPicker implements PickerBackend {
    private static final String TARGET_CLASS = "PCPanelPickerTarget";
    private static final long ACTIVATION_POLICY_ACCESSORY = 1;
    private static final long STYLE_TITLED_CLOSABLE = 1 | 2;
    private static final long FLOATING_WINDOW_LEVEL = 3;
    /** NSWindowCollectionBehaviorCanJoinAllSpaces | NSWindowCollectionBehaviorFullScreenAuxiliary: also over a full-screen app. */
    private static final long COLLECTION_BEHAVIOR = 1 | 1 << 8;
    private static final long ORIENTATION_VERTICAL = 1;
    private static final long ALIGN_TRAILING = 6;
    private static final long EVENT_MASK_ANY = -1L;
    private static final long EVENT_TYPE_KEY_DOWN = 10;
    private static final int KEY_DOWN_ARROW = 125;
    private static final int KEY_UP_ARROW = 126;
    private static final double EVENT_WAIT_SECONDS = 0.05;
    private static final double MARGIN = 16;
    private static final double SPACING = 6;
    private static final double MIN_WIDTH = 320;
    private static final int NO_HIGHLIGHT = Integer.MIN_VALUE;

    /** {@code - (void)action:(id)sender}, and the window notifications ({@code windowWillClose:(NSNotification *)}). */
    public interface ActionImp extends Callback {
        void invoke(Pointer self, Pointer cmd, Pointer sender);
    }

    private final AtomicInteger pendingHighlight = new AtomicInteger(NO_HIGHLIGHT);
    private volatile boolean closePending;

    // Held for the life of the process: the runtime keeps only the native function pointers.
    private final ActionImp onPick = (self, cmd, sender) -> guard(() -> choose((int) Pointer.nativeValue(msg(sender, "tag"))));
    private final ActionImp onCancel = (self, cmd, sender) -> guard(this::cancel);
    private final ActionImp onWillClose = (self, cmd, notification) -> guard(this::closed);
    /** The window stopped being the key window (the user went elsewhere): that ends the picker like Esc does. */
    private final ActionImp onResignKey = (self, cmd, notification) -> guard(this::cancel);

    // Main thread only.
    private final List<Pointer> buttons = new ArrayList<>();
    private @Nullable PickerListener listener;
    private @Nullable Pointer window;
    private int highlighted = -1;
    private boolean finished;
    private boolean done;

    @Override
    public int run(PickerModel model, PickerListener listener) {
        try {
            return MacMainThread.hold(() -> runHere(model, listener));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return PickerMain.EXIT_UNAVAILABLE;
        }
    }

    private int runHere(PickerModel model, PickerListener listener) {
        this.listener = listener;
        NativeLibrary.getInstance("AppKit");
        var mode = NativeLibrary.getInstance("Foundation").getGlobalVariableAddress("NSDefaultRunLoopMode").getPointer(0);
        var app = msg(cls("NSApplication"), "sharedApplication");
        if (app == null || mode == null) {
            PickerMain.log("AppKit is unavailable");
            return PickerMain.EXIT_UNAVAILABLE;
        }
        var pool = poolPush();
        try {
            msg(app, "setActivationPolicy:", ACTIVATION_POLICY_ACCESSORY);
            msg(app, "finishLaunching");
            window = build(model, msg(msg(targetClass(), "alloc"), "init"));
            msg(app, "activateIgnoringOtherApps:", (byte) 1);
            msg(window, "makeKeyAndOrderFront:", (Pointer) null);
            msg(window, "orderFrontRegardless"); // also in front when macOS keeps another app active
        } finally {
            poolPop(pool);
        }

        var nextEvent = sel("nextEventMatchingMask:untilDate:inMode:dequeue:");
        while (!done) {
            var iteration = poolPush();
            try {
                var until = msg(cls("NSDate"), "dateWithTimeIntervalSinceNow:", EVENT_WAIT_SECONDS);
                var event = send(app, nextEvent, EVENT_MASK_ANY, until, mode, (byte) 1);
                if (event != null && !arrowKey(event)) {
                    msg(app, "sendEvent:", event);
                }
                runCommands();
            } finally {
                poolPop(iteration);
            }
        }
        return 0;
    }

    private Pointer build(PickerModel model, Pointer target) {
        var stack = msg(msg(cls("NSStackView"), "alloc"), "init");
        msg(stack, "setOrientation:", ORIENTATION_VERTICAL);
        msg(stack, "setAlignment:", ALIGN_TRAILING);
        msg(stack, "setSpacing:", SPACING);
        msg(stack, "setTranslatesAutoresizingMaskIntoConstraints:", (byte) 0);
        activate(msg(msg(stack, "widthAnchor"), "constraintGreaterThanOrEqualToConstant:", MIN_WIDTH));

        var hint = msg(cls("NSTextField"), "wrappingLabelWithString:", nsString(model.hint()));
        msg(hint, "setTextColor:", msg(cls("NSColor"), "secondaryLabelColor"));
        addFullWidth(stack, hint);

        var items = model.items();
        for (var i = 0; i < items.size(); i++) {
            var button = msg(cls("NSButton"), "buttonWithTitle:target:action:", nsString(title(items.get(i))), target, sel("pick:"));
            msg(button, "setTag:", (long) i);
            addFullWidth(stack, button);
            buttons.add(button);
        }
        var cancel = msg(cls("NSButton"), "buttonWithTitle:target:action:", nsString("Cancel"), target, sel("cancel:"));
        msg(cancel, "setKeyEquivalent:", nsString("\u001b"));
        msg(stack, "addArrangedSubview:", cancel);
        msg(stack, "setCustomSpacing:afterView:", SPACING * 2, buttons.isEmpty() ? hint : buttons.getLast());

        var container = msg(msg(cls("NSView"), "alloc"), "init");
        msg(container, "addSubview:", stack);
        activate(msg(msg(stack, "leadingAnchor"), "constraintEqualToAnchor:constant:", msg(container, "leadingAnchor"), MARGIN));
        activate(msg(msg(container, "trailingAnchor"), "constraintEqualToAnchor:constant:", msg(stack, "trailingAnchor"), MARGIN));
        activate(msg(msg(stack, "topAnchor"), "constraintEqualToAnchor:constant:", msg(container, "topAnchor"), MARGIN));
        activate(msg(msg(container, "bottomAnchor"), "constraintEqualToAnchor:constant:", msg(stack, "bottomAnchor"), MARGIN));

        var controller = msg(msg(cls("NSViewController"), "alloc"), "init");
        msg(controller, "setView:", container);
        var created = msg(cls("NSWindow"), "windowWithContentViewController:", controller);
        msg(created, "retain");
        msg(created, "setStyleMask:", STYLE_TITLED_CLOSABLE);
        msg(created, "setTitle:", nsString(model.title()));
        msg(created, "setLevel:", FLOATING_WINDOW_LEVEL);
        msg(created, "setCollectionBehavior:", COLLECTION_BEHAVIOR);
        msg(created, "setDelegate:", target);
        highlight(model.highlight(), created);
        msg(created, "center");
        return created;
    }

    private static String title(PickerModel.Item item) {
        var title = item.marked() ? "✓ " + item.label() : item.label();
        return item.detail().isBlank() ? title : title + "  —  " + item.detail();
    }

    /** Adds {@code view} to the stack, as wide as the stack. */
    private static void addFullWidth(Pointer stack, Pointer view) {
        msg(stack, "addArrangedSubview:", view);
        activate(msg(msg(view, "widthAnchor"), "constraintEqualToAnchor:", msg(stack, "widthAnchor")));
    }

    private static void activate(Pointer constraint) {
        msg(constraint, "setActive:", (byte) 1);
    }

    @Override
    public void highlight(int index) {
        pendingHighlight.set(index);
    }

    @Override
    public void close() {
        closePending = true;
    }

    private void runCommands() {
        if (closePending && !finished) {
            finished = true;
            msg(window, "close");
            done = true;
            return;
        }
        var index = pendingHighlight.getAndSet(NO_HIGHLIGHT);
        if (index != NO_HIGHLIGHT) {
            highlight(index, window);
        }
    }

    /** Up and down move the highlight a row, as they do in a list; true when {@code event} was one of them. */
    private boolean arrowKey(Pointer event) {
        if (Pointer.nativeValue(msg(event, "type")) != EVENT_TYPE_KEY_DOWN || !window.equals(msg(event, "window"))) {
            return false;
        }
        var key = (int) (Pointer.nativeValue(msg(event, "keyCode")) & 0xFFFF);
        if (key != KEY_DOWN_ARROW && key != KEY_UP_ARROW) {
            return false;
        }
        var next = Math.clamp(highlighted + (key == KEY_DOWN_ARROW ? 1 : -1), 0, buttons.size() - 1);
        if (next != highlighted && !finished && listener != null) {
            highlight(next, window);
            listener.highlighted(next);
        }
        return true;
    }

    /** Makes row {@code index} the default button, the one Return presses. */
    private void highlight(int index, Pointer in) {
        if (index < 0 || index >= buttons.size() || index == highlighted) {
            return;
        }
        if (highlighted >= 0) {
            msg(buttons.get(highlighted), "setKeyEquivalent:", nsString(""));
        }
        highlighted = index;
        var button = buttons.get(index);
        msg(button, "setKeyEquivalent:", nsString("\r"));
        msg(in, "makeFirstResponder:", button);
    }

    private void choose(int index) {
        if (finished || listener == null) {
            return;
        }
        finished = true;
        listener.chosen(index);
        msg(window, "close");
        done = true;
    }

    private void cancel() {
        if (finished || listener == null) {
            return;
        }
        finished = true;
        listener.cancelled();
        msg(window, "close");
        done = true;
    }

    /** The window closed: by its close button, unless a choice or cancel closed it. */
    private void closed() {
        if (!finished && listener != null) {
            finished = true;
            listener.cancelled();
        }
        done = true;
    }

    private Pointer targetClass() {
        var existing = cls(TARGET_CLASS);
        if (existing != null) {
            return existing;
        }
        var created = objc("objc_allocateClassPair").invokePointer(new Object[] { cls("NSObject"), TARGET_CLASS, 0L });
        if (created == null) {
            throw new IllegalStateException("Unable to create " + TARGET_CLASS);
        }
        addMethod(created, "pick:", onPick);
        addMethod(created, "cancel:", onCancel);
        addMethod(created, "windowWillClose:", onWillClose);
        addMethod(created, "windowDidResignKey:", onResignKey);
        objc("objc_registerClassPair").invokeVoid(new Object[] { created });
        return created;
    }

    private static void addMethod(Pointer target, String selector, Callback imp) {
        if (objc("class_addMethod").invokeInt(new Object[] { target, sel(selector), imp, "v@:@" }) == 0) {
            throw new IllegalStateException("Unable to add " + selector + " to " + TARGET_CLASS);
        }
    }

    private static void guard(Runnable action) {
        try {
            action.run();
        } catch (Throwable e) {
            PickerMain.log("Picker callback failed: " + e);
        }
    }

    private static Pointer nsString(String value) {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        var memory = new Memory(bytes.length + 1L);
        memory.write(0, bytes, 0, bytes.length);
        memory.setByte(bytes.length, (byte) 0);
        return msg(cls("NSString"), "stringWithUTF8String:", memory);
    }

    private static Pointer poolPush() {
        return objc("objc_autoreleasePoolPush").invokePointer(new Object[0]);
    }

    private static void poolPop(Pointer pool) {
        objc("objc_autoreleasePoolPop").invokeVoid(new Object[] { pool });
    }

    private static Pointer cls(String name) {
        return objc("objc_getClass").invokePointer(new Object[] { name });
    }

    private static Pointer sel(String name) {
        return objc("sel_registerName").invokePointer(new Object[] { name });
    }

    private static Pointer msg(Pointer receiver, String selector, Object... args) {
        return send(receiver, sel(selector), args);
    }

    private static Pointer send(Pointer receiver, Pointer selector, Object... args) {
        var all = new Object[args.length + 2];
        all[0] = receiver;
        all[1] = selector;
        System.arraycopy(args, 0, all, 2, args.length);
        return objc("objc_msgSend").invokePointer(all);
    }

    private static Function objc(String name) {
        return Function.getFunction("objc", name);
    }
}
