package com.getpcpanel.integration.volume.platform.windows;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

/**
 * JNA binding for {@code NtQueryInformationProcess}, which JNA's bundled libraries omit. {@link ProcessCommandLine}
 * reads another process's command line with it.
 *
 * <p>Must be {@code --initialize-at-run-time} in the native image (it calls {@code Native.load}) and registered for
 * reflection (see {@code JnaWin32ReflectionConfig}) plus proxy-config.json.
 */
public interface WinNtDll extends StdCallLibrary {
    WinNtDll INSTANCE = Native.load("ntdll", WinNtDll.class, W32APIOptions.DEFAULT_OPTIONS);

    /** Returns an NTSTATUS; 0 is success. */
    int NtQueryInformationProcess(HANDLE process, int informationClass, Pointer information, int length, IntByReference returnLength);
}
