package com.getpcpanel.integration.volume.overlay;

import javax.annotation.Nullable;

import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.sun.jna.Function;
import com.sun.jna.platform.win32.GDI32;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HBITMAP;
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
 * The overlay as a Win32 layered window on the primary monitor ({@code CreateWindowEx} + {@code UpdateLayeredWindow},
 * over JNA). The window is of the built-in {@code "STATIC"} class, so it needs no window procedure of our own. It
 * belongs to the presenter's thread, which handles its messages in {@link #idle}.
 */
class Win32OverlaySurface implements OverlaySurface {
    private static final String WINDOW_CLASS = "STATIC";

    // Window styles / flags missing from JNA's WinUser.
    private static final int WS_EX_TOOLWINDOW = 0x00000080;
    private static final int WS_EX_NOACTIVATE = 0x08000000;
    private static final int ULW_ALPHA = 0x00000002;
    private static final byte AC_SRC_ALPHA = 0x01;
    private static final int PM_REMOVE = 0x0001;
    private static final int SPI_GETWORKAREA = 0x0030;

    @Nullable private HWND window;
    private boolean visible;
    private Rect shownAt = new Rect(0, 0, 0, 0);

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public boolean show(OverlayFrame frame) {
        var user32 = User32.INSTANCE;
        if (window == null) {
            window = createWindow();
        }
        idle();
        var free = freeOfTaskbar();
        var picture = frame.picture(1, free.width(), free.height());
        shownAt = frame.place().in(free, picture.width(), picture.height());
        pushBitmap(picture.pixels(), shownAt);
        if (!visible) {
            user32.ShowWindow(window, WinUser.SW_SHOWNA);
            visible = true;
        }
        return true;
    }

    /** The part of the primary monitor that the taskbar and other bars leave free, asked each time as they can move. */
    static Rect freeOfTaskbar() {
        var area = new int[4]; // left, top, right, bottom
        if (Function.getFunction("user32", "SystemParametersInfoW").invokeInt(new Object[] { SPI_GETWORKAREA, 0, area, 0 }) == 0) {
            return new Rect(0, 0, User32.INSTANCE.GetSystemMetrics(WinUser.SM_CXSCREEN), User32.INSTANCE.GetSystemMetrics(WinUser.SM_CYSCREEN));
        }
        return new Rect(area[0], area[1], area[2] - area[0], area[3] - area[1]);
    }

    private static HWND createWindow() {
        var exStyle = WinUser.WS_EX_LAYERED | WinUser.WS_EX_TRANSPARENT | User32.WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE;
        var created = User32.INSTANCE.CreateWindowEx(exStyle, WINDOW_CLASS, "PCPanel Volume Overlay",
                WinUser.WS_POPUP, 0, 0, 1, 1, null, null, Kernel32.INSTANCE.GetModuleHandle(null), null);
        if (created == null) {
            throw failure("CreateWindowEx");
        }
        return created;
    }

    @Override
    public void hide() {
        if (visible) {
            User32.INSTANCE.ShowWindow(window, WinUser.SW_HIDE);
            visible = false;
        }
    }

    @Override
    @Nullable
    public Mouse mouse() {
        var at = new POINT();
        if (!visible || !User32.INSTANCE.GetCursorPos(at)) {
            return null;
        }
        var x = at.x - shownAt.x();
        var y = at.y - shownAt.y();
        return x >= 0 && y >= 0 && x < shownAt.width() && y < shownAt.height() ? new Mouse(x, y, false) : null;
    }

    @Override
    public void idle() {
        var user32 = User32.INSTANCE;
        var msg = new MSG();
        while (user32.PeekMessage(msg, null, 0, 0, PM_REMOVE)) {
            user32.TranslateMessage(msg);
            user32.DispatchMessage(msg);
        }
    }

    /** Pushes premultiplied pixels into the layered window via {@code UpdateLayeredWindow}. */
    private void pushBitmap(int[] pixels, Rect at) {
        var user32 = User32.INSTANCE;
        var gdi32 = GDI32.INSTANCE;

        var screenDC = user32.GetDC(null);
        var memDC = gdi32.CreateCompatibleDC(screenDC);
        HBITMAP bitmap = null;
        HANDLE oldBitmap = null;
        try {
            var bmi = new BITMAPINFO();
            bmi.bmiHeader.biWidth = at.width();
            bmi.bmiHeader.biHeight = -at.height();            // negative → top-down DIB (the picture's row order)
            bmi.bmiHeader.biPlanes = 1;
            bmi.bmiHeader.biBitCount = 32;
            bmi.bmiHeader.biCompression = WinGDI.BI_RGB;

            var ppvBits = new PointerByReference();
            bitmap = gdi32.CreateDIBSection(memDC, bmi, WinGDI.DIB_RGB_COLORS, ppvBits, null, 0);
            if (bitmap == null) {
                throw failure("CreateDIBSection");
            }
            ppvBits.getValue().write(0, pixels, 0, pixels.length);
            oldBitmap = gdi32.SelectObject(memDC, bitmap);

            var blend = new BLENDFUNCTION();
            blend.SourceConstantAlpha = (byte) 0xFF;
            blend.AlphaFormat = AC_SRC_ALPHA;
            if (!user32.UpdateLayeredWindow(window, screenDC, new POINT(at.x(), at.y()), new SIZE(at.width(), at.height()), memDC, new POINT(0, 0), 0, blend, ULW_ALPHA)) {
                throw failure("UpdateLayeredWindow");
            }
        } finally {
            if (oldBitmap != null) {
                gdi32.SelectObject(memDC, oldBitmap);
            }
            if (bitmap != null) {
                gdi32.DeleteObject(bitmap);
            }
            gdi32.DeleteDC(memDC);
            user32.ReleaseDC(null, screenDC);
        }
    }

    private static IllegalStateException failure(String call) {
        return new IllegalStateException(call + " failed (error " + Kernel32.INSTANCE.GetLastError() + ")");
    }
}
