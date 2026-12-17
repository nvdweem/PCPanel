package com.getpcpanel.integration.volume.platform.windows;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

/**
 * JNA binding for the version-resource functions of {@code version.dll}. {@link ProductName} reads an executable's
 * product name with it.
 *
 * <p>Must be {@code --initialize-at-run-time} in the native image (it calls {@code Native.load}) and registered for
 * reflection (see {@code JnaWin32ReflectionConfig}) plus proxy-config.json.
 */
public interface WinVersion extends StdCallLibrary {
    WinVersion INSTANCE = Native.load("version", WinVersion.class, W32APIOptions.DEFAULT_OPTIONS);

    int GetFileVersionInfoSize(String fileName, IntByReference handle);

    boolean GetFileVersionInfo(String fileName, int handle, int length, Pointer data);

    boolean VerQueryValue(Pointer block, String subBlock, PointerByReference buffer, IntByReference length);
}
