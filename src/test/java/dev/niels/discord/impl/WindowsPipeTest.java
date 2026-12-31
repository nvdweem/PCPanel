package dev.niels.discord.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.ptr.IntByReference;

@EnabledOnOs(OS.WINDOWS)
class WindowsPipeTest {
    /** Pipes of Windows' own services, which every user may open: the first runs as NETWORK SERVICE, the other as SYSTEM. */
    private static final String[] OF_ANOTHER_ACCOUNT = { "\\\\.\\pipe\\wkssvc", "\\\\.\\pipe\\srvsvc" };

    private String name;
    private HANDLE server;

    @BeforeEach
    void serve() {
        name = "\\\\.\\pipe\\pcpanel-test-" + UUID.randomUUID() + "-";
        // Not the first index, so the ones without a pipe are passed over.
        server = Kernel32.INSTANCE.CreateNamedPipe(name + 2, WinBase.PIPE_ACCESS_DUPLEX, WinBase.PIPE_TYPE_BYTE, 1, 65536, 65536, 0, null);
        assertNotEquals(WinBase.INVALID_HANDLE_VALUE, server);
    }

    @AfterEach
    void stop() {
        Kernel32.INSTANCE.CloseHandle(server);
    }

    @Test
    void aPipeOfTheUserIsUsedAndIsWrittenToWhileAReadWaits() throws Exception {
        try (var sut = WindowsPipeConnection.openFirstAvailable(name)) {
            assertNotNull(sut);
            var read = CompletableFuture.supplyAsync(() -> {
                try {
                    return sut.readFrame();
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
            var sent = new byte[100_000];
            sent[99_999] = 7;
            var written = CompletableFuture.runAsync(() -> {
                try {
                    sut.writeFrame(1, sent);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
            var received = serverRead(8 + sent.length);
            written.get();
            assertArrayEquals(DiscordIpcFraming.encode(1, sent), received);
            assertFalse(read.isDone());
            var answer = DiscordIpcFraming.encode(3, "{}".getBytes());
            assertTrue(Kernel32.INSTANCE.WriteFile(server, answer, answer.length, new IntByReference(), null));
            assertEquals(3, read.get().opcode());
            assertEquals("{}", new String(read.get().body()));
        }
    }

    @Test
    void closingEndsAReadThatWaits() throws Exception {
        var sut = WindowsPipe.open(name + 2);
        var read = CompletableFuture.supplyAsync(() -> {
            try {
                return sut.read(8);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        sut.close();
        assertFalse(sut.isOpen());
        assertThrows(ExecutionException.class, read::get);
        assertThrows(IOException.class, () -> sut.write(new byte[1]));
        sut.close();
    }

    @Test
    void aPipeOfAnotherAccountIsRefused() {
        for (var path : OF_ANOTHER_ACCOUNT) {
            var refused = assertThrows(IOException.class, () -> WindowsPipe.open(path));
            assertEquals(path + " belongs to another user", refused.getMessage());
        }
    }

    @Test
    void withoutAPipeThereIsNoConnection() {
        assertThrows(IOException.class, () -> WindowsPipe.open(name + 1));
        assertNull(WindowsPipeConnection.openFirstAvailable(name + "none-"));
    }

    private byte[] serverRead(int length) {
        var all = new byte[length];
        for (var done = 0; done < length; ) {
            var part = new byte[length - done];
            var count = new IntByReference();
            assertTrue(Kernel32.INSTANCE.ReadFile(server, part, part.length, count, null));
            System.arraycopy(part, 0, all, done, count.getValue());
            done += count.getValue();
        }
        return all;
    }
}
