package dev.niels.discord.impl;

import java.io.EOFException;
import java.io.IOException;
import java.util.function.Predicate;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import lombok.extern.log4j.Log4j2;

/**
 * The client end of a Windows named pipe, opened for reading and writing at the same time (overlapped I/O). Every session on
 * the PC shares the pipe names, so another account can be the one that serves a name; {@link #open} therefore looks at who
 * owns the pipe, on the handle everything is then sent over, before anything is.
 *
 * <p>The owner and not the server's process id: a server can change that id, but making another account the owner takes
 * administrator rights.
 */
@Log4j2
final class WindowsPipe implements AutoCloseable {
    private static final int GENERIC_READ_WRITE = 0xC0000000;
    private static final int OPEN_EXISTING = 3;
    private static final int FILE_FLAG_OVERLAPPED = 0x40000000;
    /** The server may see who connects, but not act as them. */
    private static final int SECURITY_SQOS_PRESENT_IDENTIFICATION = 0x00110000;
    private static final int SE_KERNEL_OBJECT = 6;
    private static final int OWNER_SECURITY_INFORMATION = 1;
    private static final int TOKEN_QUERY = 8;
    private static final int TOKEN_USER = 1;
    private static final int WIN_BUILTIN_ADMINISTRATORS_SID = 26;
    private static final int ERROR_BROKEN_PIPE = 109;
    private static final int ERROR_IO_PENDING = 997;
    /** Also stands for the current process, which would pass the check of the owner. */
    private static final long INVALID_HANDLE = -1;
    private static final int OVERLAPPED_SIZE = 32;
    private static final int OVERLAPPED_EVENT = 24;

    private final Pointer handle;
    private boolean open = true;
    /** Reads and writes under way; the last one to end closes the handle once the pipe is closed. */
    private int active;

    private WindowsPipe(Pointer handle) {
        this.handle = handle;
    }

    static WindowsPipe open(String path) throws IOException {
        return open(path, WindowsPipe::isOurs);
    }

    /** @param trusted tells by the SID of the pipe's owner whether to talk to it */
    static WindowsPipe open(String path, Predicate<Pointer> trusted) throws IOException {
        var handle = kernel32("CreateFileW").invokePointer(new Object[] { new WString(path), GENERIC_READ_WRITE, 0, null, OPEN_EXISTING,
                FILE_FLAG_OVERLAPPED | SECURITY_SQOS_PRESENT_IDENTIFICATION, null });
        if (handle == null || Pointer.nativeValue(handle) == INVALID_HANDLE) {
            throw new IOException("Unable to open " + path + " (error " + Native.getLastError() + ")");
        }
        var pipe = new WindowsPipe(handle);
        try {
            if (!pipe.ownerIs(trusted)) {
                log.warn("Not using {}: another user of this PC serves it", path);
                throw new IOException(path + " belongs to another user");
            }
            return pipe;
        } catch (IOException | RuntimeException e) {
            pipe.close();
            throw e;
        }
    }

    private boolean ownerIs(Predicate<Pointer> trusted) throws IOException {
        var owner = new PointerByReference();
        var descriptor = new PointerByReference();
        var error = advapi32("GetSecurityInfo").invokeInt(new Object[] { handle, SE_KERNEL_OBJECT, OWNER_SECURITY_INFORMATION, owner, null, null, null, descriptor });
        if (error != 0) {
            throw new IOException("The owner of the pipe is unknown (error " + error + ")");
        }
        try {
            return owner.getValue() != null && trusted.test(owner.getValue());
        } finally {
            kernel32("LocalFree").invokePointer(new Object[] { descriptor.getValue() });
        }
    }

    /**
     * Whether {@code owner} is the user PCPanel runs as, or the administrators: Windows makes them the owner of what a program
     * that runs as administrator makes, as Discord can, and they can read the user's files anyway.
     */
    private static boolean isOurs(Pointer owner) {
        if (advapi32("IsWellKnownSid").invokeInt(new Object[] { owner, WIN_BUILTIN_ADMINISTRATORS_SID }) != 0) {
            return true;
        }
        var token = new PointerByReference();
        if (advapi32("OpenProcessToken").invokeInt(new Object[] { kernel32("GetCurrentProcess").invokePointer(new Object[0]), TOKEN_QUERY, token }) == 0) {
            return false;
        }
        try (var user = new Memory(256)) { // a SID takes at most 68 bytes, behind a pointer to it and its attributes
            return advapi32("GetTokenInformation").invokeInt(new Object[] { token.getValue(), TOKEN_USER, user, (int) user.size(), new IntByReference() }) != 0
                    && advapi32("EqualSid").invokeInt(new Object[] { user.getPointer(0), owner }) != 0;
        } finally {
            closeHandle(token.getValue());
        }
    }

    /** Reads until {@code length} bytes came in. */
    byte[] read(int length) throws IOException {
        if (length == 0) {
            return new byte[0];
        }
        try (var buffer = new Memory(length)) {
            transferAll("ReadFile", buffer);
            return buffer.getByteArray(0, length);
        }
    }

    void write(byte[] bytes) throws IOException {
        try (var buffer = new Memory(bytes.length)) {
            buffer.write(0, bytes, 0, bytes.length);
            transferAll("WriteFile", buffer);
        }
    }

    private void transferAll(String function, Memory buffer) throws IOException {
        for (var done = 0L; done < buffer.size(); ) {
            var count = transfer(function, buffer.share(done), (int) (buffer.size() - done));
            if (count <= 0) {
                throw new EOFException("Discord pipe closed");
            }
            done += count;
        }
    }

    /** One read or write, waited for. {@link #close} ends the wait. */
    private int transfer(String function, Pointer buffer, int length) throws IOException {
        var event = kernel32("CreateEventW").invokePointer(new Object[] { null, 1, 0, null });
        if (event == null) {
            throw failure(function);
        }
        try (var overlapped = new Memory(OVERLAPPED_SIZE)) {
            overlapped.clear();
            overlapped.setPointer(OVERLAPPED_EVENT, event);
            begin(function, buffer, length, overlapped);
            try {
                var count = new IntByReference();
                if (kernel32("GetOverlappedResult").invokeInt(new Object[] { handle, overlapped, count, 1 }) == 0) {
                    throw failure(function);
                }
                return count.getValue();
            } finally {
                end();
            }
        } finally {
            closeHandle(event);
        }
    }

    /** Started under the lock, so that {@link #close} either cancels it or keeps it from starting. */
    private synchronized void begin(String function, Pointer buffer, int length, Pointer overlapped) throws IOException {
        if (!open) {
            throw new IOException("The Discord pipe is closed");
        }
        if (kernel32(function).invokeInt(new Object[] { handle, buffer, length, null, overlapped }) == 0 && Native.getLastError() != ERROR_IO_PENDING) {
            throw failure(function);
        }
        active++;
    }

    private synchronized void end() {
        if (--active == 0 && !open) {
            closeHandle(handle);
        }
    }

    private static IOException failure(String function) {
        var error = Native.getLastError();
        return error == ERROR_BROKEN_PIPE ? new EOFException("Discord pipe closed") : new IOException("Discord pipe " + function + " failed (error " + error + ")");
    }

    synchronized boolean isOpen() {
        return open;
    }

    /** Ends a read or write that waits, and never waits itself. */
    @Override
    public synchronized void close() {
        if (!open) {
            return;
        }
        open = false;
        if (active == 0) {
            closeHandle(handle);
        } else {
            kernel32("CancelIoEx").invokeInt(new Object[] { handle, null });
        }
    }

    private static void closeHandle(Pointer handle) {
        kernel32("CloseHandle").invokeInt(new Object[] { handle });
    }

    private static Function kernel32(String name) {
        return Function.getFunction("kernel32", name);
    }

    private static Function advapi32(String name) {
        return Function.getFunction("advapi32", name);
    }
}
