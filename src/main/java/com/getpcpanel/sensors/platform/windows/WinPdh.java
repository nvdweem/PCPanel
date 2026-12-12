package com.getpcpanel.sensors.platform.windows;

import javax.annotation.Nullable;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

/**
 * JNA binding for the performance-counter functions in {@code pdh} the GPU load needs. Declared here because JNA's
 * bundled {@code Pdh} has no {@code PdhGetFormattedCounterArray}; handles are plain {@link Pointer}s and the returned
 * array is raw memory, so nothing but this interface needs registering for the native image.
 *
 * <p>Must be {@code --initialize-at-run-time} in the native image (it calls {@code Native.load}) and registered for
 * reflection (see {@code JnaWin32ReflectionConfig}) plus proxy-config.json.
 */
public interface WinPdh extends StdCallLibrary {
    WinPdh INSTANCE = Native.load("pdh", WinPdh.class);

    int ERROR_SUCCESS = 0;
    int PDH_MORE_DATA = 0x800007D2;
    int PDH_FMT_DOUBLE = 0x00000200;
    int PDH_FMT_NOCAP100 = 0x00008000;
    /** {@code sizeof(PDH_FMT_COUNTERVALUE_ITEM_W)} on x64: the name pointer, then CStatus, padding and the 8-byte value. */
    int ITEM_SIZE = 24;
    int ITEM_STATUS_OFFSET = 8;
    int ITEM_VALUE_OFFSET = 16;

    int PdhOpenQueryW(@Nullable WString szDataSource, @Nullable Pointer dwUserData, PointerByReference phQuery);

    int PdhAddEnglishCounterW(Pointer hQuery, WString szFullCounterPath, @Nullable Pointer dwUserData, PointerByReference phCounter);

    int PdhCollectQueryData(Pointer hQuery);

    int PdhGetFormattedCounterArrayW(Pointer hCounter, int dwFormat, IntByReference lpdwBufferSize, IntByReference lpdwItemCount, @Nullable Pointer itemBuffer);

    int PdhCloseQuery(Pointer hQuery);
}
