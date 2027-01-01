package com.getpcpanel.integration.volume.overlay;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import javax.annotation.Nullable;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.sun.jna.Function;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.GDI32;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HBITMAP;
import com.sun.jna.platform.win32.WinDef.HDC;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.POINT;
import com.sun.jna.platform.win32.WinGDI;
import com.sun.jna.platform.win32.WinGDI.BITMAPINFO;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.platform.win32.WinUser.BLENDFUNCTION;
import com.sun.jna.platform.win32.WinUser.MSG;
import com.sun.jna.platform.win32.WinUser.SIZE;
import com.sun.jna.ptr.PointerByReference;

/**
 * A layered Win32 window that takes the mouse. It is of the built-in {@code "STATIC"} class and needs no window procedure
 * of our own: everything the mouse does is posted to the queue of its thread, where {@link #inputs} reads it. With
 * {@code SS_NOTIFY} such a window takes clicks at all, and {@code WS_EX_NOACTIVATE} keeps them from making it the active
 * one. See-through pixels let clicks through.
 */
class Win32PointerWindow implements PointerWindow {
    private static final int SS_NOTIFY = 0x0100;
    private static final int WS_EX_TOOLWINDOW = 0x00000080;
    private static final int WS_EX_NOACTIVATE = 0x08000000;
    private static final int ULW_ALPHA = 0x00000002;
    private static final byte AC_SRC_ALPHA = 0x01;
    private static final int PM_REMOVE = 0x0001;
    private static final int QS_ALLINPUT = 0x04FF;
    private static final int MONITOR_DEFAULTTONULL = 0;
    private static final int MONITOR_DEFAULTTOPRIMARY = 1;
    /** A {@code MONITORINFO} in ints: its size in bytes, the monitor, the part taskbars leave free, and flags. */
    private static final int MONITOR_INTS = 10;

    private static final int WM_MOUSEMOVE = 0x0200;
    private static final int WM_LBUTTONDOWN = 0x0201;
    private static final int WM_LBUTTONUP = 0x0202;
    private static final int WM_LBUTTONDBLCLK = 0x0203;
    private static final int WM_RBUTTONUP = 0x0205;
    private static final int WM_MOUSEWHEEL = 0x020A;
    private static final int WHEEL_DELTA = 120;
    /** The left, right and middle mouse button. */
    private static final int[] BUTTONS = { 0x01, 0x02, 0x04 };

    @Nullable private HWND window;
    private boolean visible;
    private Rect at = new Rect(0, 0, 0, 0);
    /** Whether the mouse button went down on the window and isn't up yet. */
    private boolean down;
    /** Part of a notch, from a wheel or touchpad that reports smaller steps. */
    private int wheel;
    private boolean noticesOutside;
    /** Whether a mouse button was down when it was last looked at. */
    private boolean held;

    // What the window shows, kept so that only changed rows are written.
    @Nullable private HDC memory;
    @Nullable private HBITMAP bitmap;
    @Nullable private HANDLE before;
    @Nullable private Pointer bits;

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public Optional<Screen> screenAt(Point place) {
        return screen(place, MONITOR_DEFAULTTONULL);
    }

    @Override
    public Screen primaryScreen() {
        return screen(new Point(0, 0), MONITOR_DEFAULTTOPRIMARY).orElseGet(() -> new Screen(Win32OverlaySurface.freeOfTaskbar(), 1));
    }

    private static Optional<Screen> screen(Point place, int otherwise) {
        var packed = place.x() & 0xFFFFFFFFL | (long) place.y() << 32; // a POINT by value
        var monitor = user32("MonitorFromPoint").invokePointer(new Object[] { packed, otherwise });
        var info = new int[MONITOR_INTS];
        info[0] = MONITOR_INTS * Integer.BYTES;
        if (monitor == null || user32("GetMonitorInfoW").invokeInt(new Object[] { monitor, info }) == 0) {
            return Optional.empty();
        }
        return Optional.of(new Screen(new Rect(info[5], info[6], info[7] - info[5], info[8] - info[6]), 1));
    }

    @Override
    @Nullable
    public Point mouse() {
        var point = new POINT();
        return User32.INSTANCE.GetCursorPos(point) ? new Point(point.x, point.y) : null;
    }

    @Override
    public void show(int[] pixels, Rect place, int top, int rows) {
        if (window == null) {
            window = createWindow();
        }
        var resized = bits == null || place.width() != at.width() || place.height() != at.height();
        if (resized) {
            createBitmap(place.width(), place.height());
        }
        var from = resized ? 0 : top * place.width();
        var count = resized ? pixels.length : rows * place.width();
        bits.write((long) from * Integer.BYTES, pixels, from, count);
        at = place;
        ShownPointerWindows.at(this, at);

        var blend = new BLENDFUNCTION();
        blend.SourceConstantAlpha = (byte) 0xFF;
        blend.AlphaFormat = AC_SRC_ALPHA;
        if (!User32.INSTANCE.UpdateLayeredWindow(window, null, new POINT(place.x(), place.y()), new SIZE(place.width(), place.height()), memory, new POINT(0, 0), 0, blend,
                ULW_ALPHA)) {
            throw failure("UpdateLayeredWindow");
        }
        if (!visible) {
            User32.INSTANCE.ShowWindow(window, WinUser.SW_SHOWNA);
            visible = true;
            pressed(); // what was pressed before counts for nothing
        }
    }

    @Override
    public void move(int x, int y) {
        at = new Rect(x, y, at.width(), at.height());
        ShownPointerWindows.at(this, at);
        User32.INSTANCE.SetWindowPos(window, null, x, y, 0, 0, WinUser.SWP_NOSIZE | WinUser.SWP_NOZORDER | WinUser.SWP_NOACTIVATE);
    }

    private static HWND createWindow() {
        var exStyle = WinUser.WS_EX_LAYERED | User32.WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE;
        var created = User32.INSTANCE.CreateWindowEx(exStyle, "STATIC", "PCPanel", WinUser.WS_POPUP | SS_NOTIFY, 0, 0, 1, 1, null, null,
                Kernel32.INSTANCE.GetModuleHandle(null), null);
        if (created == null) {
            throw failure("CreateWindowEx");
        }
        return created;
    }

    private void createBitmap(int width, int height) {
        releaseBitmap();
        var info = new BITMAPINFO();
        info.bmiHeader.biWidth = width;
        info.bmiHeader.biHeight = -height; // negative: the first row on top
        info.bmiHeader.biPlanes = 1;
        info.bmiHeader.biBitCount = 32;
        info.bmiHeader.biCompression = WinGDI.BI_RGB;
        memory = GDI32.INSTANCE.CreateCompatibleDC(null);
        var data = new PointerByReference();
        bitmap = GDI32.INSTANCE.CreateDIBSection(memory, info, WinGDI.DIB_RGB_COLORS, data, null, 0);
        if (bitmap == null) {
            releaseBitmap();
            throw failure("CreateDIBSection");
        }
        bits = data.getValue();
        before = GDI32.INSTANCE.SelectObject(memory, bitmap);
    }

    private void releaseBitmap() {
        if (before != null) {
            GDI32.INSTANCE.SelectObject(memory, before);
        }
        if (bitmap != null) {
            GDI32.INSTANCE.DeleteObject(bitmap);
        }
        if (memory != null) {
            GDI32.INSTANCE.DeleteDC(memory);
        }
        before = null;
        bitmap = null;
        memory = null;
        bits = null;
    }

    @Override
    public List<Input> inputs(int millis) {
        user32("MsgWaitForMultipleObjects").invokeInt(new Object[] { 0, null, 0, millis, QS_ALLINPUT });
        var inputs = new ArrayList<Input>();
        var msg = new MSG();
        while (User32.INSTANCE.PeekMessage(msg, null, 0, 0, PM_REMOVE)) {
            if (msg.hWnd != null && msg.hWnd.equals(window)) {
                read(msg, inputs);
            }
            User32.INSTANCE.DispatchMessage(msg);
        }
        if (down && !holdsMouse()) { // losing the mouse isn't posted to the queue
            down = false;
            inputs.add(new Input(Kind.lost, 0, 0));
        }
        if (noticesOutside && visible && pressed()) {
            var mouse = mouse();
            if (mouse != null && !ShownPointerWindows.isAt(mouse.x(), mouse.y())) {
                inputs.add(new Input(Kind.outside, mouse.x(), mouse.y()));
            }
        }
        return inputs;
    }

    @Override
    public void noticeClicksOutside() {
        noticesOutside = true;
    }

    /** Whether a mouse button went down since this was last asked, on any window. */
    private boolean pressed() {
        var now = false;
        var since = false;
        for (var button : BUTTONS) {
            var state = User32.INSTANCE.GetAsyncKeyState(button);
            now |= (state & 0x8000) != 0;
            since |= (state & 1) != 0; // and up again already
        }
        var went = now && !held || since && !now && !held;
        held = now;
        return went;
    }

    private void read(MSG msg, List<Input> inputs) {
        var x = msg.pt.x; // on the screen, when it happened
        var y = msg.pt.y;
        switch (msg.message) {
            case WM_LBUTTONDOWN, WM_LBUTTONDBLCLK -> { // quick presses come as a double click
                user32("SetCapture").invokePointer(new Object[] { window });
                down = true;
                inputs.add(new Input(Kind.down, x, y));
            }
            case WM_LBUTTONUP -> {
                if (down) {
                    down = false;
                    user32("ReleaseCapture").invokeInt(new Object[0]);
                    inputs.add(new Input(Kind.up, x, y));
                }
            }
            case WM_MOUSEMOVE -> inputs.add(new Input(Kind.move, x, y));
            case WM_RBUTTONUP -> inputs.add(new Input(Kind.menu, x, y));
            case WM_MOUSEWHEEL -> {
                wheel += (short) (msg.wParam.longValue() >> 16);
                var notches = wheel / WHEEL_DELTA;
                wheel -= notches * WHEEL_DELTA;
                if (notches != 0) {
                    inputs.add(new Input(Kind.scroll, x, y, notches));
                }
            }
            default -> {
            }
        }
    }

    private boolean holdsMouse() {
        var holder = user32("GetCapture").invokePointer(new Object[0]);
        return holder != null && window != null && holder.equals(window.getPointer());
    }

    @Override
    public void hide() {
        ShownPointerWindows.gone(this);
        if (down) {
            down = false;
            user32("ReleaseCapture").invokeInt(new Object[0]);
        }
        if (visible) {
            visible = false;
            User32.INSTANCE.ShowWindow(window, WinUser.SW_HIDE);
        }
        releaseBitmap(); // it is as large as the device, and may not be needed for hours
    }

    private static Function user32(String name) {
        return Function.getFunction("user32", name);
    }

    private static IllegalStateException failure(String call) {
        return new IllegalStateException(call + " failed (error " + Kernel32.INSTANCE.GetLastError() + ")");
    }
}
