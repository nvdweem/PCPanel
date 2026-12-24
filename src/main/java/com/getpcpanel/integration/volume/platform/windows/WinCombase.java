package com.getpcpanel.integration.volume.platform.windows;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

/**
 * JNA binding for the Windows Runtime functions of {@code combase.dll}: activating a WinRT class and its strings.
 * {@link WindowsMediaPlayback} reads the media sessions with it.
 *
 * <p>Must be {@code --initialize-at-run-time} in the native image (it calls {@code Native.load}) and registered for
 * reflection (see {@code JnaWin32ReflectionConfig}) plus proxy-config.json.
 */
public interface WinCombase extends StdCallLibrary {
    WinCombase INSTANCE = Native.load("combase", WinCombase.class, W32APIOptions.DEFAULT_OPTIONS);

    int RO_INIT_MULTITHREADED = 1;

    int RoInitialize(int initType);

    int RoGetActivationFactory(Pointer activatableClassId, Pointer iid, PointerByReference factory);

    int WindowsCreateString(WString sourceString, int length, PointerByReference string);

    int WindowsDeleteString(Pointer string);

    Pointer WindowsGetStringRawBuffer(Pointer string, IntByReference length);
}
