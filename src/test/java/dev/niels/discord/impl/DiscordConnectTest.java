package dev.niels.discord.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Discord holds a connection back until its turn, so an earlier one can still time out or be answered meanwhile. */
class DiscordConnectTest {
    private static final String READY = "{\"cmd\":\"DISPATCH\",\"evt\":\"READY\",\"data\":{\"user\":{\"id\":\"1\",\"username\":\"%s\"}}}";
    private List<FakePipe> pipes;
    private DiscordRpcClientImpl client;

    @BeforeEach
    void setUp() {
        pipes = new ArrayList<>();
        client = new DiscordRpcClientImpl() {
            @Override
            DiscordIpcConnection openConnection() {
                var pipe = new FakePipe();
                pipes.add(pipe);
                return pipe;
            }
        };
        client.setClientId("app");
    }

    @AfterEach
    void tearDown() {
        client.disconnect();
        pipes.forEach(FakePipe::end);
    }

    @Test
    void takesCommandsOnlyOnceDiscordAnswered() throws Exception {
        var connecting = client.connect();
        assertTrue(client.isConnected());
        assertFalse(client.isReady());
        pipes.get(0).answer(READY.formatted("me"));
        connecting.get(10, TimeUnit.SECONDS);
        assertTrue(client.isReady());
        client.disconnect();
        assertFalse(client.isReady());
    }

    @Test
    void anEarlierConnectionTimingOutLeavesTheNewOneAlone() throws Exception {
        var earlier = client.connect();
        var connecting = client.connect();
        earlier.completeExceptionally(new TimeoutException());
        assertTrue(client.isConnected());
        pipes.get(1).answer(READY.formatted("me"));
        connecting.get(10, TimeUnit.SECONDS);
        assertTrue(client.isReady());
    }

    @Test
    void theConnectionThatTimesOutIsDropped() {
        client.connect().completeExceptionally(new TimeoutException());
        assertFalse(client.isConnected());
    }

    @Test
    void anAnswerToAnEarlierConnectionIsNotForTheNewOne() throws Exception {
        client.connect();
        var connecting = client.connect();
        pipes.get(0).answer(READY.formatted("earlier"));
        assertTrue(pipes.get(0).ended.await(10, TimeUnit.SECONDS));
        assertFalse(connecting.isDone());
        assertFalse(client.isReady());
        pipes.get(1).answer(READY.formatted("me"));
        assertEquals("me", connecting.get(10, TimeUnit.SECONDS).username());
    }

    @Test
    void aCommandStillWaitingFailsWithItsConnection() throws Exception {
        var connecting = client.connect();
        pipes.get(0).answer(READY.formatted("me"));
        connecting.get(10, TimeUnit.SECONDS);
        var command = client.send("GET_VOICE_SETTINGS", null);
        client.disconnect();
        assertTrue(command.isDone());
        assertThrows(CompletionException.class, command::join);
    }

    /** A pipe that, as on Windows, stays in its read after it was closed until something arrives. */
    private static final class FakePipe implements DiscordIpcConnection {
        private static final Frame END = new Frame(-1, new byte[0]);
        private final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
        /** Closed by the thread that reads, which is the last thing it does. */
        private final CountDownLatch ended = new CountDownLatch(1);
        private volatile boolean open = true;

        void answer(String json) {
            frames.add(new Frame(1, json.getBytes(StandardCharsets.UTF_8)));
        }

        void end() {
            frames.add(END);
        }

        @Override
        public void writeFrame(int opcode, byte[] payload) {
        }

        @Override
        public Frame readFrame() throws IOException {
            try {
                var frame = frames.take();
                if (frame == END) {
                    throw new IOException("closed");
                }
                return frame;
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            open = false;
            if ("discord-ipc-read".equals(Thread.currentThread().getName())) {
                ended.countDown();
            }
        }
    }
}
