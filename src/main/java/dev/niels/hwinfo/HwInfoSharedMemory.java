package dev.niels.hwinfo;

import java.nio.ByteBuffer;
import java.util.List;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinNT;

/**
 * HWiNFO's sensor readings, read from the shared memory it publishes while its "Shared Memory Support" option is on.
 * Each {@link #read()} opens the mapping, copies it and closes it again, so a restarted HWiNFO is picked up and no
 * view keeps a stale mapping alive. Windows only.
 */
public final class HwInfoSharedMemory {
    static final String MAPPING_NAME = "Global\\HWiNFO_SENS_SM2";

    /** The current readings; none while HWiNFO is not running or not sharing its sensors. */
    public List<HwInfoReading> read() {
        var kernel32 = Kernel32.INSTANCE;
        var mapping = kernel32.OpenFileMapping(WinBase.FILE_MAP_READ, false, MAPPING_NAME);
        if (mapping == null || WinBase.INVALID_HANDLE_VALUE.equals(mapping)) {
            return List.of();
        }
        try {
            return read(kernel32, mapping);
        } finally {
            kernel32.CloseHandle(mapping);
        }
    }

    private static List<HwInfoReading> read(Kernel32 kernel32, WinNT.HANDLE mapping) {
        var view = kernel32.MapViewOfFile(mapping, WinBase.FILE_MAP_READ, 0, 0, 0);
        if (view == null) {
            return List.of();
        }
        try {
            var size = HwInfoParser.requiredSize(copy(view, HwInfoParser.HEADER_SIZE));
            if (size > Integer.MAX_VALUE) {
                return List.of();
            }
            return HwInfoParser.parse(copy(view, (int) size));
        } finally {
            kernel32.UnmapViewOfFile(view);
        }
    }

    private static ByteBuffer copy(Pointer view, int size) {
        return ByteBuffer.wrap(view.getByteArray(0, size));
    }
}
