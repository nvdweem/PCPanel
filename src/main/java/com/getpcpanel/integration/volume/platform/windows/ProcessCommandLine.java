package com.getpcpanel.integration.volume.platform.windows;

import javax.annotation.Nullable;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.ptr.IntByReference;

import lombok.extern.log4j.Log4j2;

/** The command line another process was started with. */
@Log4j2
final class ProcessCommandLine {
    private static final int PROCESS_QUERY_LIMITED_INFORMATION = 0x1000;
    /** {@code ProcessCommandLineInformation}: answers a {@code UNICODE_STRING} followed by its characters. */
    private static final int COMMAND_LINE_INFORMATION = 60;
    private static final int STATUS_INFO_LENGTH_MISMATCH = 0xC0000004;
    private static final int INITIAL_SIZE = 4096;

    private ProcessCommandLine() {
    }

    /** Null when the process is gone or may not be read (one running as another user or elevated). */
    @Nullable
    static String of(int pid) {
        try {
            return read(pid);
        } catch (Throwable e) {
            log.debug("Unable to read the command line of {}", pid, e);
            return null;
        }
    }

    @Nullable
    private static String read(int pid) {
        var handle = Kernel32.INSTANCE.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid);
        if (handle == null) {
            return null;
        }
        try {
            var needed = new IntByReference();
            var size = INITIAL_SIZE;
            for (var attempt = 0; attempt < 2; attempt++) {
                var buffer = new Memory(size);
                var status = WinNtDll.INSTANCE.NtQueryInformationProcess(handle, COMMAND_LINE_INFORMATION, buffer, size, needed);
                if (status == 0) {
                    // UNICODE_STRING: USHORT Length (bytes), USHORT MaximumLength, padding to pointer size, PWSTR Buffer
                    var bytes = buffer.getShort(0) & 0xFFFF;
                    var text = buffer.getPointer(Native.POINTER_SIZE);
                    return text == null ? null : new String(text.getCharArray(0, bytes / 2));
                }
                if (status != STATUS_INFO_LENGTH_MISMATCH || needed.getValue() <= size) {
                    return null;
                }
                size = needed.getValue();
            }
            return null;
        } finally {
            Kernel32.INSTANCE.CloseHandle(handle);
        }
    }
}
