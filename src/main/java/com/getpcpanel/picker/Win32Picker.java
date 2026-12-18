package com.getpcpanel.picker;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import javax.annotation.Nullable;

import com.getpcpanel.picker.PickerPainter.Theme;
import com.getpcpanel.util.gdiplus.GdiCanvas;
import com.getpcpanel.util.image.ArgbImage;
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
 * Cancel button. It follows the apps' light or dark mode in the Windows 11 style: a title bar in the window's own
 * colour, rounded corners, flat rows with the highlighted one a rounded fill marked with the accent colour. The rows
 * and the button are drawn with GDI+ ({@link PickerPainter}), so their rounded edges and text are smooth. A click or Enter
 * chooses a row, the arrow keys move the highlight, Esc closes the window, and so does going to another window.
 *
 * <p>The window is themed before it is first shown, and takes the foreground by attaching to the input of the window
 * that has it, since a background process may not simply take it (Windows would flash the window instead).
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
    private static final int BUTTON_WIDTH = 96;
    private static final int BUTTON_HEIGHT = 32;
    private static final int FONT_POINTS = 10;
    /** How far the accent moves towards white in dark mode, where Windows 11 shows a lighter accent. */
    private static final double DARK_ACCENT_LIGHTEN = 0.35;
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
    private static final int BS_OWNERDRAW = 0x000B;
    private static final int ODT_BUTTON = 4;
    private static final int ODS_FOCUS = 0x0010;
    private static final int WM_CTLCOLORLISTBOX = 0x0134;
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
    private static final int DWMWA_WINDOW_CORNER_PREFERENCE = 33;
    private static final int DWMWCP_ROUND = 2;
    private static final int DWMWA_CAPTION_COLOR = 35;
    /** HKEY_CURRENT_USER, sign-extended as a handle. */
    private static final long HKEY_CURRENT_USER = (int) 0x80000001;
    private static final int RRF_RT_REG_DWORD = 0x10;

    private static final int WM_DESTROY = 0x0002;
    private static final int WM_ACTIVATE = 0x0006;
    private static final int WA_INACTIVE = 0;
    private static final int WM_SETFOCUS = 0x0007;
    private static final int WM_CLOSE = 0x0010;
    private static final int WM_SETREDRAW = 0x000B;
    private static final int RDW_INVALIDATE = 0x0001;
    private static final int RDW_FRAME = 0x0400;
    private static final int WM_SETFONT = 0x0030;
    private static final int WM_DRAWITEM = 0x002B;
    private static final int WM_MEASUREITEM = 0x002C;
    private static final int WM_VKEYTOITEM = 0x002E;
    private static final int WM_COMMAND = 0x0111;
    private static final int WM_CTLCOLORSTATIC = 0x0138;
    private static final int WM_LBUTTONDOWN = 0x0201;
    private static final int WM_PARENTNOTIFY = 0x0210;
    private static final int WM_COMMANDS = 0x8000 + 1; // WM_APP + 1
    private static final int WM_TIMER = 0x0113;
    private static final int PRERENDER_TIMER = 1;
    /** A paint slower than this is logged: a frame at 120 Hz. */
    private static final long SLOW_PAINT_NANOS = 8_000_000;
    /** A highlight that waits longer than this for the window is logged. */
    private static final long SLOW_HIGHLIGHT_NANOS = 30_000_000;
    private static final int LB_ADDSTRING = 0x0180;
    private static final int LB_SETCURSEL = 0x0186;
    private static final int LB_GETCURSEL = 0x0188;
    private static final int LB_ITEMFROMPOINT = 0x01A9;
    private static final int LB_GETITEMRECT = 0x0198;
    private static final int LB_ERR = -1;
    private static final int LB_GETTOPINDEX = 0x018E;
    private static final int SPI_GETLISTBOXSMOOTHSCROLLING = 0x1006;
    private static final int SPI_GETCLIENTAREAANIMATION = 0x1042;
    /** A message that takes longer than this to handle is traced. */
    private static final long SLOW_MESSAGE_NANOS = 4_000_000;
    private static final int LBN_SELCHANGE = 1;
    private static final int BN_CLICKED = 0;
    private static final int VK_RETURN = 0x0D;
    private static final int VK_ESCAPE = 0x1B;
    private static final int ODS_SELECTED = 0x0001;
    private static final int SW_SHOWNORMAL = 1;
    private static final int IDC_ARROW = 32512;
    private static final int COLOR_HIGHLIGHT = 13;
    private static final int TRANSPARENT = 1;
    private static final int FW_NORMAL = 400;
    private static final int DEFAULT_CHARSET = 1;
    private static final int CLEARTYPE_QUALITY = 5;
    private static final int DIB_RGB_COLORS = 0;
    private static final int BITMAPINFOHEADER_SIZE = 40;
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
    /** When the pending highlight arrived, to log one that waits for the window. */
    private volatile long highlightArrived;
    private final Queue<PickerProtocol.Icon> pendingIcons = new ConcurrentLinkedQueue<>();
    private volatile boolean closePending;
    private volatile @Nullable HWND hwnd;

    // UI thread only.
    private List<PickerModel.Item> items = List.of();
    private ArgbImage[] icons = new ArgbImage[0];
    /**
     * Each row's finished pixels, plain and highlighted, as copied onto the list: a row is drawn once and every paint
     * after that, the list's scroll animation included, is a copy. Rows not shown yet are drawn while the window is
     * idle (see {@link #prerenderNext}).
     */
    private Memory[][] rendered = new Memory[0][];
    private int renderedWidth;
    private int renderedHeight;
    private @Nullable GdiCanvas rowCanvas;
    private @Nullable PickerListener listener;
    private @Nullable HWND list;
    private @Nullable Pointer font;
    private double scale = 1;
    private boolean finished;
    private Theme theme = Theme.LIGHT;
    private @Nullable PickerPainter painter;
    private @Nullable Pointer background;

    @Override
    public int run(PickerModel model, PickerListener listener) {
        this.listener = listener;
        items = model.items();
        icons = new ArgbImage[items.size()];
        rendered = new Memory[items.size()][2];
        Function.getFunction("user32", "SetProcessDpiAwarenessContext").invokeInt(new Object[] { new Pointer(PER_MONITOR_AWARE_V2) });
        scale = Function.getFunction("user32", "GetDpiForSystem").invokeInt(new Object[0]) / 96.0;
        theme = appsUseDarkMode() ? Theme.DARK : Theme.LIGHT;
        painter = new PickerPainter(theme, accent(theme), scale, Win32Picker::fontInstalled);
        background = solidBrush(colorRef(theme.background()));
        font = createFont(FW_NORMAL);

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
            var started = System.nanoTime();
            User32.INSTANCE.TranslateMessage(msg);
            User32.INSTANCE.DispatchMessage(msg);
            if (PickerTrace.on() && System.nanoTime() - started > SLOW_MESSAGE_NANOS) {
                PickerTrace.event("window: message 0x" + Integer.toHexString(msg.message) + " to the " + (msg.hWnd != null && msg.hWnd.equals(list) ? "list" : "window")
                        + " took " + PickerTrace.since(started));
            }
        }
        deleteObject(font);
        deleteObject(background);
        if (rowCanvas != null) {
            rowCanvas.close();
        }
        return 0;
    }

    /** Whether the user picked dark mode for apps (Settings, Personalisation, Colours). */
    private static boolean appsUseDarkMode() {
        var light = registryDword("Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "AppsUseLightTheme");
        return light != null && light == 0;
    }

    /** A DWORD value under HKEY_CURRENT_USER, or null when it is not there. */
    private static @Nullable Integer registryDword(String key, String name) {
        try (var value = new Memory(4); var size = new Memory(4)) {
            size.setInt(0, 4);
            var result = Function.getFunction("advapi32", "RegGetValueW").invokeInt(new Object[] { new Pointer(HKEY_CURRENT_USER),
                    new WString(key), new WString(name), RRF_RT_REG_DWORD, null, value, size });
            return result == 0 ? value.getInt(0) : null;
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            return null;
        }
    }

    /**
     * The user's accent colour as 0xRRGGBB, as Windows 11 marks a selection with it: the accent itself in light mode,
     * a lighter shade of it in dark mode.
     */
    private static int accent(Theme theme) {
        var accent = systemAccent();
        if (!theme.dark()) {
            return accent;
        }
        var r = lighten(accent >> 16 & 0xFF);
        var g = lighten(accent >> 8 & 0xFF);
        var b = lighten(accent & 0xFF);
        return r << 16 | g << 8 | b;
    }

    private static int lighten(int channel) {
        return (int) Math.round(channel + (255 - channel) * DARK_ACCENT_LIGHTEN);
    }

    private static int systemAccent() {
        // The accent the user picked (0xAABBGGRR), which is what Windows' own controls use.
        var picked = registryDword("Software\\Microsoft\\Windows\\DWM", "AccentColor");
        if (picked != null) {
            return colorRef(picked & 0xFFFFFF);
        }
        try (var color = new Memory(4); var opaque = new Memory(4)) {
            if (Function.getFunction("dwmapi", "DwmGetColorizationColor").invokeInt(new Object[] { color, opaque }) == 0) {
                return color.getInt(0) & 0xFFFFFF;
            }
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            // No DWM: the system highlight colour below.
        }
        return colorRef(Function.getFunction("user32", "GetSysColor").invokeInt(new Object[] { COLOR_HIGHLIGHT }));
    }

    /** Whether a font family is installed; none is when GDI+ cannot say (the painter then uses Segoe UI). */
    private static boolean fontInstalled(String family) {
        try {
            return GdiCanvas.isInstalled(family);
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            PickerMain.log("Could not look up the font " + family + ": " + e);
            return false;
        }
    }

    private static void dwmAttribute(HWND window, int attribute, int value) {
        try (var data = new Memory(4)) {
            data.setInt(0, value);
            Function.getFunction("dwmapi", "DwmSetWindowAttribute").invokeInt(new Object[] { window, attribute, data, 4 });
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            // Older Windows: the window keeps the system's frame.
        }
    }

    /**
     * Shows the window and gives it the keyboard. The process runs in the background, which Windows does not let take
     * the foreground (it would flash the window's taskbar entry instead), so it briefly shares the input state of the
     * thread that has the foreground window.
     */
    private static void showActive(HWND window, @Nullable HWND focus) {
        var user32 = User32.INSTANCE;
        var foreground = user32.GetForegroundWindow();
        var own = Function.getFunction("kernel32", "GetCurrentThreadId").invokeInt(new Object[0]);
        var other = foreground == null ? 0 : Function.getFunction("user32", "GetWindowThreadProcessId").invokeInt(new Object[] { foreground, null });
        var attachThreadInput = Function.getFunction("user32", "AttachThreadInput");
        var attached = other != 0 && other != own && attachThreadInput.invokeInt(new Object[] { own, other, 1 }) != 0;
        try {
            user32.ShowWindow(window, SW_SHOWNORMAL);
            Function.getFunction("user32", "BringWindowToTop").invokeInt(new Object[] { window });
            user32.SetForegroundWindow(window);
            user32.SetFocus(focus);
        } finally {
            if (attached) {
                attachThreadInput.invokeInt(new Object[] { own, other, 0 });
            }
        }
    }

    @Override
    public void highlight(int index) {
        highlightArrived = System.nanoTime();
        pendingHighlight.set(index);
        wake();
    }

    @Override
    public void icon(int row, ArgbImage image) {
        pendingIcons.add(new PickerProtocol.Icon(row, image));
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
        wClass.hbrBackground = new HBRUSH(background);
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
        // Themed before anything is shown, so the window never appears in the wrong colours first.
        dwmAttribute(window, DWMWA_USE_IMMERSIVE_DARK_MODE, theme.dark() ? 1 : 0);
        dwmAttribute(window, DWMWA_WINDOW_CORNER_PREFERENCE, DWMWCP_ROUND);
        dwmAttribute(window, DWMWA_CAPTION_COLOR, colorRef(theme.background()));
        var hint = child(window, 0, "STATIC", model.hint(), WS_CHILD | WS_VISIBLE | SS_NOPREFIX, px(MARGIN), hintTop, inner, px(HINT_HEIGHT), 0);
        list = child(window, 0, "LISTBOX", "",
                WS_CHILD | WS_VISIBLE | WS_VSCROLL | WS_TABSTOP | LBS_NOTIFY | LBS_OWNERDRAWFIXED | LBS_HASSTRINGS | LBS_NOINTEGRALHEIGHT | LBS_WANTKEYBOARDINPUT,
                px(MARGIN), listTop, inner, listHeight, LIST_ID);
        if (theme.dark()) {
            // The list's scroll bar in the dark style of Explorer.
            Function.getFunction("uxtheme", "SetWindowTheme").invokeInt(new Object[] { list, new WString("DarkMode_Explorer"), null });
        }
        var cancel = child(window, 0, "BUTTON", "Cancel", WS_CHILD | WS_VISIBLE | WS_TABSTOP | BS_OWNERDRAW,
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

        PickerTrace.event("window: smooth list scrolling " + systemFlag(SPI_GETLISTBOXSMOOTHSCROLLING) + ", animations " + systemFlag(SPI_GETCLIENTAREAANIMATION));
        showActive(window, list);
        PickerTrace.event("window: shown");
        Function.getFunction("user32", "SetTimer").invokePointer(new Object[] { window, new Pointer(PRERENDER_TIMER), 1, null });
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
        PickerProtocol.Icon icon;
        //noinspection NestedAssignment
        while ((icon = pendingIcons.poll()) != null) {
            if (icon.row() >= 0 && icon.row() < icons.length) {
                icons[icon.row()] = icon.image();
                PickerTrace.event("window: icon " + icon.row() + " applied");
                rendered[icon.row()] = new Memory[2];
                try (var rect = new Memory(16)) {
                    if (send(list, LB_GETITEMRECT, icon.row(), Pointer.nativeValue(rect)) != LB_ERR) {
                        Function.getFunction("user32", "InvalidateRect").invokeInt(new Object[] { list, rect, 0 });
                    }
                }
            }
        }
        var index = pendingHighlight.getAndSet(NO_HIGHLIGHT);
        var waited = System.nanoTime() - highlightArrived;
        if (index != NO_HIGHLIGHT && waited > SLOW_HIGHLIGHT_NANOS && hwnd != null) {
            PickerMain.log("A highlight waited " + waited / 1_000_000 + " ms for the window");
        }
        if (index != NO_HIGHLIGHT && index >= 0 && index < items.size()) {
            var top = send(list, LB_GETTOPINDEX, 0, 0);
            var started = System.nanoTime();
            select(index, (int) top);
            PickerTrace.event("window: selected row " + index + " in " + PickerTrace.since(started) + ", top row " + top + " -> " + send(list, LB_GETTOPINDEX, 0, 0));
        }
    }

    /**
     * Highlights row {@code index}. A row outside the rows in view makes the list scroll, which with Windows' smooth list
     * scrolling on is an animation that holds this thread for about a third of a second. A list that is not redrawing
     * scrolls at once, so for such a row redrawing is off while it is selected, and the list is repainted after, from
     * the kept rows, scroll bar included: it lies outside the rows, and moved while the list was not drawing.
     */
    private void select(int index, int top) {
        var client = new RECT();
        User32.INSTANCE.GetClientRect(list, client);
        var visible = Math.max(1, (client.bottom - client.top) / Math.max(1, px(ROW_HEIGHT)));
        if (index >= top && index < top + visible) {
            send(list, LB_SETCURSEL, index, 0); // Sends no LBN_SELCHANGE, so this is not reported back.
            return;
        }
        send(list, WM_SETREDRAW, 0, 0);
        send(list, LB_SETCURSEL, index, 0);
        send(list, WM_SETREDRAW, 1, 0);
        Function.getFunction("user32", "RedrawWindow").invokeInt(new Object[] { list, null, null, RDW_INVALIDATE | RDW_FRAME });
    }

    @Override
    public LRESULT callback(HWND window, int uMsg, WPARAM wParam, LPARAM lParam) {
        switch (uMsg) {
            case WM_TIMER -> {
                if (wParam.longValue() == PRERENDER_TIMER) {
                    prerenderNext(window);
                    return new LRESULT(0);
                }
            }
            case WM_COMMANDS -> {
                runCommands();
                return new LRESULT(0);
            }
            case WM_ACTIVATE -> {
                // The user went to another window: that ends the picker like Esc does. Posted, so the window is not
                // destroyed while Windows is still switching the activation.
                if ((wParam.longValue() & 0xFFFF) == WA_INACTIVE && !finished) {
                    User32.INSTANCE.PostMessage(window, WM_CLOSE, new WPARAM(0), new LPARAM(0));
                }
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
                var draw = new Pointer(lParam.longValue());
                if (draw.getInt(0) == ODT_BUTTON) {
                    drawButton(draw);
                } else {
                    drawItem(draw);
                }
                return new LRESULT(1);
            }
            case WM_CTLCOLORSTATIC -> {
                // The help line on the window's own background, in the dimmer text colour.
                var hdc = new Pointer(wParam.longValue());
                gdi("SetBkMode", hdc, TRANSPARENT);
                gdi("SetTextColor", hdc, colorRef(theme.subtext()));
                return new LRESULT(Pointer.nativeValue(background));
            }
            case WM_CTLCOLORLISTBOX -> {
                // The rows sit on the window's own background, not on a white box.
                return new LRESULT(Pointer.nativeValue(background));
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

    /** One row, copied onto the list box from its finished pixels, drawn first when it has none yet. */
    private void drawItem(Pointer draw) {
        var index = draw.getInt(DRAWITEM_ITEM_ID);
        if (index < 0 || index >= items.size() || painter == null) {
            return;
        }
        var started = System.nanoTime();
        var selected = (draw.getInt(DRAWITEM_ITEM_STATE) & ODS_SELECTED) != 0;
        var rect = rectAt(draw);
        var kept = renderedWidth == rect.right - rect.left && rendered[index][selected ? 1 : 0] != null;
        var pixels = rendered(index, selected, rect.right - rect.left, rect.bottom - rect.top);
        if (pixels != null) {
            copy(draw.getPointer(DRAWITEM_HDC), rect, pixels);
        }
        PickerTrace.event("window: painted row " + index + (selected ? " highlighted" : "") + (kept ? " from kept pixels" : " drawn") + " in " + PickerTrace.since(started));
        var took = System.nanoTime() - started;
        if (took > SLOW_PAINT_NANOS) {
            PickerMain.log("Painting row " + index + (selected ? " (highlighted)" : "") + " took " + took / 1_000_000 + " ms");
        }
    }

    /** Row {@code index}'s pixels at {@code width} by {@code height}: kept ones, or drawn now and kept. */
    private @Nullable Memory rendered(int index, boolean highlighted, int width, int height) {
        if (width <= 0 || height <= 0 || painter == null) {
            return null;
        }
        if (width != renderedWidth || height != renderedHeight) {
            // The list changed size (its scroll bar came or went): every kept row is the wrong size.
            for (var row = 0; row < rendered.length; row++) {
                rendered[row] = new Memory[2];
            }
            if (rowCanvas != null) {
                rowCanvas.close();
            }
            rowCanvas = null;
            renderedWidth = width;
            renderedHeight = height;
        }
        var slot = highlighted ? 1 : 0;
        var kept = rendered[index][slot];
        if (kept != null) {
            return kept;
        }
        try {
            if (rowCanvas == null) {
                rowCanvas = new GdiCanvas(width, height);
            }
            painter.paintRow(rowCanvas, items.get(index), highlighted, icons[index]);
            var pixels = new Memory((long) width * height * 4);
            rowCanvas.copyPremultipliedTo(pixels);
            rendered[index][slot] = pixels;
            return pixels;
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            PickerMain.log("Could not draw row " + index + ": " + e);
            return null;
        }
    }

    /**
     * Draws the next row the list has not shown yet, one per timer tick. Windows sends a timer tick only when no input,
     * command or paint is waiting, so this fills the gaps without delaying any of them; the timer stops once every row
     * is ready.
     */
    private void prerenderNext(HWND window) {
        if (list != null && renderedWidth == 0) {
            var client = new RECT();
            User32.INSTANCE.GetClientRect(list, client);
            renderedWidth = client.right - client.left;
            renderedHeight = px(ROW_HEIGHT);
        }
        for (var row = 0; row < rendered.length; row++) {
            for (var slot = 0; slot < 2; slot++) {
                if (rendered[row][slot] == null) {
                    var started = System.nanoTime();
                    rendered(row, slot == 1, renderedWidth, renderedHeight);
                    PickerTrace.event("window: drew row " + row + (slot == 1 ? " highlighted" : "") + " ahead in " + PickerTrace.since(started));
                    return;
                }
            }
        }
        Function.getFunction("user32", "KillTimer").invokeInt(new Object[] { window, new Pointer(PRERENDER_TIMER) });
    }

    /** A Windows setting that is on or off, as {@code SystemParametersInfo} reads it. */
    private static String systemFlag(int action) {
        try (var value = new Memory(4)) {
            value.setInt(0, 0);
            Function.getFunction("user32", "SystemParametersInfoW").invokeInt(new Object[] { action, 0, value, 0 });
            return value.getInt(0) != 0 ? "on" : "off";
        }
    }

    /** Copies opaque premultiplied pixels the size of {@code rect} onto {@code hdc} there. */
    private static void copy(Pointer hdc, RECT rect, Pointer pixels) {
        var width = rect.right - rect.left;
        var height = rect.bottom - rect.top;
        try (var info = new Memory(BITMAPINFOHEADER_SIZE)) {
            info.clear();
            info.setInt(0, BITMAPINFOHEADER_SIZE);
            info.setInt(4, width);
            info.setInt(8, -height); // Top row first.
            info.setShort(12, (short) 1);
            info.setShort(14, (short) 32);
            Function.getFunction("gdi32", "SetDIBitsToDevice").invokeInt(new Object[] { hdc, rect.left, rect.top, width, height, 0, 0, 0, height,
                    pixels, info, DIB_RGB_COLORS });
        }
    }

    /** The Cancel button, drawn by the painter: pressed while held, outlined in the accent while it has the focus. */
    private void drawButton(Pointer draw) {
        if (painter == null) {
            return;
        }
        var state = draw.getInt(DRAWITEM_ITEM_STATE);
        var rect = rectAt(draw);
        paint(draw.getPointer(DRAWITEM_HDC), rect,
                canvas -> painter.paintButton(canvas, "Cancel", (state & ODS_SELECTED) != 0, (state & ODS_FOCUS) != 0));
    }

    /**
     * Draws into a GDI+ canvas the size of {@code rect} and copies it onto {@code hdc} there. The canvas is opaque, so
     * its premultiplied pixels are the colours themselves.
     */
    private static void paint(Pointer hdc, RECT rect, Consumer<GdiCanvas> drawing) {
        var width = rect.right - rect.left;
        var height = rect.bottom - rect.top;
        if (width <= 0 || height <= 0) {
            return;
        }
        try (var canvas = new GdiCanvas(width, height); var bits = new Memory((long) width * height * 4)) {
            drawing.accept(canvas);
            canvas.copyPremultipliedTo(bits);
            copy(hdc, rect, bits);
        } catch (RuntimeException | UnsatisfiedLinkError e) {
            PickerMain.log("Could not draw: " + e);
        }
    }

    private static RECT rectAt(Pointer draw) {
        var rect = new RECT();
        rect.left = draw.getInt(DRAWITEM_RECT);
        rect.top = draw.getInt(DRAWITEM_RECT + 4);
        rect.right = draw.getInt(DRAWITEM_RECT + 8);
        rect.bottom = draw.getInt(DRAWITEM_RECT + 12);
        return rect;
    }

    private static Pointer solidBrush(int color) {
        return Function.getFunction("gdi32", "CreateSolidBrush").invokePointer(new Object[] { color });
    }

    /** Swaps an 0xRRGGBB colour to a COLORREF (0x00BBGGRR), and back. */
    static int colorRef(int hex) {
        return (hex & 0xFF) << 16 | hex & 0xFF00 | hex >> 16 & 0xFF;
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
