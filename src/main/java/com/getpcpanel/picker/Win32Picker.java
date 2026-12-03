package com.getpcpanel.picker;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.annotation.Nullable;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.BOOL;
import com.sun.jna.platform.win32.WinDef.DWORD;
import com.sun.jna.platform.win32.WinDef.HBRUSH;
import com.sun.jna.platform.win32.WinDef.HCURSOR;
import com.sun.jna.platform.win32.WinDef.HMENU;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.LPARAM;
import com.sun.jna.platform.win32.WinDef.LRESULT;
import com.sun.jna.platform.win32.WinDef.RECT;
import com.sun.jna.platform.win32.WinDef.WPARAM;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.platform.win32.WinUser.MONITORINFO;
import com.sun.jna.platform.win32.WinUser.MSG;
import com.sun.jna.platform.win32.WinUser.WNDCLASSEX;
import com.sun.jna.platform.win32.WinUser.WindowProc;

/**
 * The picker on Windows: a small always-on-top window with an owner-drawn list box, a line of help above it and a
 * Cancel button, in the system's colours and font. A click or Enter chooses a row, the arrow keys move the
 * highlight, Esc closes the window.
 *
 * <p>Everything runs on the thread that calls {@link #run}; commands from other threads are kept in fields and the
 * window is woken with a posted message.
 */
final class Win32Picker implements PickerBackend, WindowProc {
    private static final String WINDOW_CLASS = "PCPanelPicker";
    private static final int LIST_ID = 100;
    private static final int IDCANCEL = 2;
    /** Sizes in 96-DPI pixels. */
    private static final int WIDTH = 380;
    private static final int MARGIN = 14;
    private static final int GAP = 10;
    private static final int HINT_HEIGHT = 36;
    private static final int ROW_HEIGHT = 32;
    private static final int MAX_VISIBLE_ROWS = 10;
    private static final int BUTTON_WIDTH = 88;
    private static final int BUTTON_HEIGHT = 28;
    private static final int TEXT_INSET = 10;
    private static final int CHECK_WIDTH = 20;
    private static final int FONT_POINTS = 10;
    private static final int NO_HIGHLIGHT = Integer.MIN_VALUE;

    private static final int WS_POPUP = 0x80000000;
    private static final int WS_CAPTION = 0x00C00000;
    private static final int WS_SYSMENU = 0x00080000;
    private static final int WS_CHILD = 0x40000000;
    private static final int WS_VISIBLE = 0x10000000;
    private static final int WS_VSCROLL = 0x00200000;
    private static final int WS_TABSTOP = 0x00010000;
    private static final int WS_EX_TOPMOST = 0x00000008;
    private static final int WS_EX_TOOLWINDOW = 0x00000080;
    private static final int WS_EX_CLIENTEDGE = 0x00000200;
    private static final int LBS_NOTIFY = 0x0001;
    private static final int LBS_OWNERDRAWFIXED = 0x0010;
    private static final int LBS_HASSTRINGS = 0x0040;
    private static final int LBS_NOINTEGRALHEIGHT = 0x0100;
    private static final int LBS_WANTKEYBOARDINPUT = 0x0400;
    private static final int SS_NOPREFIX = 0x0080;
    private static final int BS_PUSHBUTTON = 0x0000;

    private static final int WM_DESTROY = 0x0002;
    private static final int WM_SETFOCUS = 0x0007;
    private static final int WM_CLOSE = 0x0010;
    private static final int WM_SETFONT = 0x0030;
    private static final int WM_DRAWITEM = 0x002B;
    private static final int WM_MEASUREITEM = 0x002C;
    private static final int WM_VKEYTOITEM = 0x002E;
    private static final int WM_COMMAND = 0x0111;
    private static final int WM_CTLCOLORSTATIC = 0x0138;
    private static final int WM_LBUTTONDOWN = 0x0201;
    private static final int WM_PARENTNOTIFY = 0x0210;
    private static final int WM_COMMANDS = 0x8000 + 1; // WM_APP + 1
    private static final int LB_ADDSTRING = 0x0180;
    private static final int LB_SETCURSEL = 0x0186;
    private static final int LB_GETCURSEL = 0x0188;
    private static final int LB_ITEMFROMPOINT = 0x01A9;
    private static final int LBN_SELCHANGE = 1;
    private static final int BN_CLICKED = 0;
    private static final int VK_RETURN = 0x0D;
    private static final int VK_ESCAPE = 0x1B;
    private static final int ODS_SELECTED = 0x0001;
    private static final int SW_SHOWNORMAL = 1;
    private static final int IDC_ARROW = 32512;
    private static final int COLOR_WINDOW = 5;
    private static final int COLOR_WINDOWTEXT = 8;
    private static final int COLOR_BTNFACE = 15;
    private static final int COLOR_HIGHLIGHT = 13;
    private static final int COLOR_HIGHLIGHTTEXT = 14;
    private static final int COLOR_GRAYTEXT = 17;
    private static final int TRANSPARENT = 1;
    private static final int FW_NORMAL = 400;
    private static final int FW_SEMIBOLD = 600;
    private static final int DEFAULT_CHARSET = 1;
    private static final int CLEARTYPE_QUALITY = 5;
    private static final int DT_LEFT = 0x0000;
    private static final int DT_RIGHT = 0x0002;
    private static final int DT_VCENTER = 0x0004;
    private static final int DT_SINGLELINE = 0x0020;
    private static final int DT_NOPREFIX = 0x0800;
    private static final int DT_END_ELLIPSIS = 0x8000;
    private static final int MONITOR_DEFAULTTOPRIMARY = 1;
    /** DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2: sharp text on every monitor, whatever its scaling. */
    private static final long PER_MONITOR_AWARE_V2 = -4;
    // DRAWITEMSTRUCT and MEASUREITEMSTRUCT offsets on 64-bit Windows.
    private static final int DRAWITEM_ITEM_ID = 8;
    private static final int DRAWITEM_ITEM_STATE = 16;
    private static final int DRAWITEM_HDC = 32;
    private static final int DRAWITEM_RECT = 40;
    private static final int MEASUREITEM_HEIGHT = 16;

    private final AtomicInteger pendingHighlight = new AtomicInteger(NO_HIGHLIGHT);
    private volatile boolean closePending;
    private volatile @Nullable HWND hwnd;

    // UI thread only.
    private List<PickerModel.Item> items = List.of();
    private @Nullable PickerListener listener;
    private @Nullable HWND list;
    private @Nullable Pointer font;
    private @Nullable Pointer boldFont;
    private double scale = 1;
    private boolean finished;

    @Override
    public int run(PickerModel model, PickerListener listener) {
        this.listener = listener;
        items = model.items();
        Function.getFunction("user32", "SetProcessDpiAwarenessContext").invokeInt(new Object[] { new Pointer(PER_MONITOR_AWARE_V2) });
        scale = Function.getFunction("user32", "GetDpiForSystem").invokeInt(new Object[0]) / 96.0;
        font = createFont(FW_NORMAL);
        boldFont = createFont(FW_SEMIBOLD);

        var window = createWindow(model);
        if (window == null) {
            return PickerMain.EXIT_UNAVAILABLE;
        }
        hwnd = window;
        runCommands();

        var msg = new MSG();
        int got;
        //noinspection NestedAssignment
        while ((got = User32.INSTANCE.GetMessage(msg, null, 0, 0)) != 0 && got != -1) {
            User32.INSTANCE.TranslateMessage(msg);
            User32.INSTANCE.DispatchMessage(msg);
        }
        deleteObject(font);
        deleteObject(boldFont);
        return 0;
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
        var window = hwnd;
        if (window != null) {
            User32.INSTANCE.PostMessage(window, WM_COMMANDS, new WPARAM(0), new LPARAM(0));
        }
    }

    private @Nullable HWND createWindow(PickerModel model) {
        var user32 = User32.INSTANCE;
        var hInst = Kernel32.INSTANCE.GetModuleHandle(null);
        var wClass = new WNDCLASSEX();
        wClass.hInstance = hInst;
        wClass.lpfnWndProc = this;
        wClass.lpszClassName = WINDOW_CLASS;
        wClass.hCursor = new HCURSOR(Function.getFunction("user32", "LoadCursorW").invokePointer(new Object[] { null, new Pointer(IDC_ARROW) }));
        wClass.hbrBackground = new HBRUSH(sysColorBrush(COLOR_BTNFACE));
        if (user32.RegisterClassEx(wClass).intValue() == 0) {
            PickerMain.log("Could not register the window class (error " + Kernel32.INSTANCE.GetLastError() + ")");
            return null;
        }

        var width = px(WIDTH);
        var inner = width - 2 * px(MARGIN);
        var listHeight = Math.max(1, Math.min(items.size(), MAX_VISIBLE_ROWS)) * px(ROW_HEIGHT) + px(4);
        var hintTop = px(MARGIN);
        var listTop = hintTop + px(HINT_HEIGHT) + px(GAP);
        var buttonTop = listTop + listHeight + px(GAP);
        var height = buttonTop + px(BUTTON_HEIGHT) + px(MARGIN);

        var style = WS_POPUP | WS_CAPTION | WS_SYSMENU;
        var exStyle = WS_EX_TOPMOST | WS_EX_TOOLWINDOW;
        var frame = new RECT();
        frame.right = width;
        frame.bottom = height;
        user32.AdjustWindowRectEx(frame, new DWORD(style), new BOOL(false), new DWORD(exStyle));
        var outerWidth = frame.right - frame.left;
        var outerHeight = frame.bottom - frame.top;
        var work = workArea();
        var x = work.left + (work.right - work.left - outerWidth) / 2;
        var y = work.top + (work.bottom - work.top - outerHeight) / 3;

        var window = user32.CreateWindowEx(exStyle, WINDOW_CLASS, model.title(), style, x, y, outerWidth, outerHeight, null, null, hInst, null);
        if (window == null) {
            PickerMain.log("Could not create the window (error " + Kernel32.INSTANCE.GetLastError() + ")");
            return null;
        }
        var hint = child(window, 0, "STATIC", model.hint(), WS_CHILD | WS_VISIBLE | SS_NOPREFIX, px(MARGIN), hintTop, inner, px(HINT_HEIGHT), 0);
        list = child(window, WS_EX_CLIENTEDGE, "LISTBOX", "",
                WS_CHILD | WS_VISIBLE | WS_VSCROLL | WS_TABSTOP | LBS_NOTIFY | LBS_OWNERDRAWFIXED | LBS_HASSTRINGS | LBS_NOINTEGRALHEIGHT | LBS_WANTKEYBOARDINPUT,
                px(MARGIN), listTop, inner, listHeight, LIST_ID);
        var cancel = child(window, 0, "BUTTON", "Cancel", WS_CHILD | WS_VISIBLE | WS_TABSTOP | BS_PUSHBUTTON,
                px(MARGIN) + inner - px(BUTTON_WIDTH), buttonTop, px(BUTTON_WIDTH), px(BUTTON_HEIGHT), IDCANCEL);
        for (var control : new HWND[] { hint, list, cancel }) {
            send(control, WM_SETFONT, Pointer.nativeValue(font), 1);
        }
        for (var item : items) {
            try (var text = wide(item.label())) {
                send(list, LB_ADDSTRING, 0, Pointer.nativeValue(text));
            }
        }
        send(list, LB_SETCURSEL, model.highlight(), 0);

        user32.ShowWindow(window, SW_SHOWNORMAL);
        user32.SetForegroundWindow(window);
        user32.SetFocus(list);
        return window;
    }

    /** The work area of the monitor the user is looking at: the one holding the foreground window. */
    private static RECT workArea() {
        var user32 = User32.INSTANCE;
        var monitor = user32.MonitorFromWindow(user32.GetForegroundWindow(), MONITOR_DEFAULTTOPRIMARY);
        var info = new MONITORINFO();
        if (monitor != null && user32.GetMonitorInfo(monitor, info).booleanValue()) {
            return info.rcWork;
        }
        var fallback = new RECT();
        fallback.right = user32.GetSystemMetrics(WinUser.SM_CXSCREEN);
        fallback.bottom = user32.GetSystemMetrics(WinUser.SM_CYSCREEN);
        return fallback;
    }

    private HWND child(HWND parent, int exStyle, String className, String text, int style, int x, int y, int width, int height, int id) {
        return User32.INSTANCE.CreateWindowEx(exStyle, className, text, style, x, y, width, height, parent,
                new HMENU(new Pointer(id)), Kernel32.INSTANCE.GetModuleHandle(null), null);
    }

    private void runCommands() {
        if (closePending) {
            finished = true;
            User32.INSTANCE.DestroyWindow(hwnd);
            return;
        }
        var index = pendingHighlight.getAndSet(NO_HIGHLIGHT);
        if (index != NO_HIGHLIGHT && index >= 0 && index < items.size()) {
            send(list, LB_SETCURSEL, index, 0); // Sends no LBN_SELCHANGE, so this is not reported back.
        }
    }

    @Override
    public LRESULT callback(HWND window, int uMsg, WPARAM wParam, LPARAM lParam) {
        switch (uMsg) {
            case WM_COMMANDS -> {
                runCommands();
                return new LRESULT(0);
            }
            case WM_SETFOCUS -> {
                // The window takes the focus whenever it is activated; the keys belong to the list.
                if (list != null) {
                    User32.INSTANCE.SetFocus(list);
                }
                return new LRESULT(0);
            }
            case WM_MEASUREITEM -> {
                new Pointer(lParam.longValue()).setInt(MEASUREITEM_HEIGHT, px(ROW_HEIGHT));
                return new LRESULT(1);
            }
            case WM_DRAWITEM -> {
                drawItem(new Pointer(lParam.longValue()));
                return new LRESULT(1);
            }
            case WM_CTLCOLORSTATIC -> {
                // The help line on the window's own background, in the dimmer text colour.
                var hdc = new Pointer(wParam.longValue());
                gdi("SetBkMode", hdc, TRANSPARENT);
                gdi("SetTextColor", hdc, sysColor(COLOR_GRAYTEXT));
                return new LRESULT(Pointer.nativeValue(sysColorBrush(COLOR_BTNFACE)));
            }
            case WM_VKEYTOITEM -> {
                var key = (int) (wParam.longValue() & 0xFFFF);
                if (key == VK_ESCAPE) {
                    cancel();
                    return new LRESULT(-2);
                }
                if (key == VK_RETURN) {
                    choose((int) send(list, LB_GETCURSEL, 0, 0));
                    return new LRESULT(-2);
                }
                return new LRESULT(-1); // The list box moves its selection, and reports it as LBN_SELCHANGE.
            }
            case WM_PARENTNOTIFY -> {
                if ((wParam.longValue() & 0xFFFF) == WM_LBUTTONDOWN) {
                    clicked(lParam.longValue());
                }
            }
            case WM_COMMAND -> {
                var id = (int) (wParam.longValue() & 0xFFFF);
                var code = (int) ((wParam.longValue() >> 16) & 0xFFFF);
                if (id == IDCANCEL && code == BN_CLICKED) {
                    cancel();
                    return new LRESULT(0);
                }
                if (id == LIST_ID && code == LBN_SELCHANGE && !finished && listener != null) {
                    listener.highlighted((int) send(list, LB_GETCURSEL, 0, 0));
                    return new LRESULT(0);
                }
            }
            case WM_CLOSE -> {
                if (!finished && listener != null) {
                    finished = true;
                    listener.cancelled();
                }
            }
            case WM_DESTROY -> {
                hwnd = null;
                User32.INSTANCE.PostQuitMessage(0);
                return new LRESULT(0);
            }
            default -> {
                // Everything else is the default window behaviour.
            }
        }
        return User32.INSTANCE.DefWindowProc(window, uMsg, wParam, lParam);
    }

    /**
     * A click on a row chooses it, also on the row already highlighted (which the list box would not report).
     * {@code position} is the click in the window's client coordinates.
     */
    private void clicked(long position) {
        if (list == null) {
            return;
        }
        try (var point = new Memory(8)) {
            point.setInt(0, (short) (position & 0xFFFF));
            point.setInt(4, (short) ((position >> 16) & 0xFFFF));
            Function.getFunction("user32", "MapWindowPoints").invokeInt(new Object[] { hwnd, list, point, 1 });
            var x = point.getInt(0);
            var y = point.getInt(4);
            if (x < 0 || y < 0) {
                return;
            }
            var hit = send(list, LB_ITEMFROMPOINT, 0, (y & 0xFFFFL) << 16 | (x & 0xFFFFL));
            var outside = (hit >> 16 & 0xFFFF) != 0;
            if (!outside) {
                choose((int) (hit & 0xFFFF));
            }
        }
    }

    private void choose(int index) {
        if (finished || listener == null || index < 0 || index >= items.size()) {
            return;
        }
        finished = true;
        listener.chosen(index);
        User32.INSTANCE.DestroyWindow(hwnd);
    }

    private void cancel() {
        if (finished || listener == null) {
            return;
        }
        finished = true;
        listener.cancelled();
        User32.INSTANCE.DestroyWindow(hwnd);
    }

    /** One row: a check mark for a chosen one, its label (semibold when chosen) and its note on the right. */
    private void drawItem(Pointer draw) {
        var index = draw.getInt(DRAWITEM_ITEM_ID);
        if (index < 0 || index >= items.size()) {
            return;
        }
        var item = items.get(index);
        var selected = (draw.getInt(DRAWITEM_ITEM_STATE) & ODS_SELECTED) != 0;
        var hdc = draw.getPointer(DRAWITEM_HDC);
        var rect = new RECT();
        rect.left = draw.getInt(DRAWITEM_RECT);
        rect.top = draw.getInt(DRAWITEM_RECT + 4);
        rect.right = draw.getInt(DRAWITEM_RECT + 8);
        rect.bottom = draw.getInt(DRAWITEM_RECT + 12);
        rect.write();
        Function.getFunction("user32", "FillRect").invokeInt(new Object[] { hdc, rect.getPointer(), sysColorBrush(selected ? COLOR_HIGHLIGHT : COLOR_WINDOW) });
        gdi("SetBkMode", hdc, TRANSPARENT);

        var text = new RECT();
        text.top = rect.top;
        text.bottom = rect.bottom;
        text.left = rect.left + px(TEXT_INSET);
        text.right = text.left + px(CHECK_WIDTH);
        gdi("SelectObject", hdc, font);
        gdi("SetTextColor", hdc, sysColor(selected ? COLOR_HIGHLIGHTTEXT : COLOR_WINDOWTEXT));
        if (item.marked()) {
            drawText(hdc, "✓", text, DT_LEFT);
        }
        var detailWidth = 0;
        if (!item.detail().isBlank()) {
            var detail = new RECT();
            detail.top = rect.top;
            detail.bottom = rect.bottom;
            detail.left = rect.left;
            detail.right = rect.right - px(TEXT_INSET);
            gdi("SetTextColor", hdc, sysColor(selected ? COLOR_HIGHLIGHTTEXT : COLOR_GRAYTEXT));
            drawText(hdc, item.detail(), detail, DT_RIGHT);
            detailWidth = textWidth(hdc, item.detail()) + px(TEXT_INSET);
        }
        text.left = text.right;
        text.right = rect.right - px(TEXT_INSET) - detailWidth;
        gdi("SelectObject", hdc, item.marked() ? boldFont : font);
        gdi("SetTextColor", hdc, sysColor(selected ? COLOR_HIGHLIGHTTEXT : COLOR_WINDOWTEXT));
        drawText(hdc, item.label(), text, DT_LEFT | DT_END_ELLIPSIS);
    }

    private static void drawText(Pointer hdc, String value, RECT rect, int format) {
        rect.write();
        Function.getFunction("user32", "DrawTextW").invokeInt(new Object[] { hdc, new WString(value), -1, rect.getPointer(),
                format | DT_SINGLELINE | DT_VCENTER | DT_NOPREFIX });
    }

    private static int textWidth(Pointer hdc, String value) {
        try (var size = new Memory(8)) {
            Function.getFunction("gdi32", "GetTextExtentPoint32W").invokeInt(new Object[] { hdc, new WString(value), value.length(), size });
            return size.getInt(0);
        }
    }

    private Pointer createFont(int weight) {
        return Function.getFunction("gdi32", "CreateFontW").invokePointer(new Object[] {
                -(int) Math.round(FONT_POINTS * 96 * scale / 72), 0, 0, 0, weight, 0, 0, 0, DEFAULT_CHARSET, 0, 0, CLEARTYPE_QUALITY, 0,
                new WString("Segoe UI") });
    }

    private static void deleteObject(@Nullable Pointer object) {
        if (object != null) {
            Function.getFunction("gdi32", "DeleteObject").invokeInt(new Object[] { object });
        }
    }

    private static void gdi(String function, Object... args) {
        Function.getFunction("gdi32", function).invokeInt(args);
    }

    private static int sysColor(int index) {
        return Function.getFunction("user32", "GetSysColor").invokeInt(new Object[] { index });
    }

    private static Pointer sysColorBrush(int index) {
        return Function.getFunction("user32", "GetSysColorBrush").invokePointer(new Object[] { index });
    }

    private static long send(@Nullable HWND window, int message, long wParam, long lParam) {
        return User32.INSTANCE.SendMessage(window, message, new WPARAM(wParam), new LPARAM(lParam)).longValue();
    }

    private static Memory wide(String value) {
        var text = new Memory((value.length() + 1L) * 2);
        text.setWideString(0, value);
        return text;
    }

    private int px(int pixels) {
        return (int) Math.round(pixels * scale);
    }
}
