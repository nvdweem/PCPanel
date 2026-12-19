package com.getpcpanel.device.provider.midi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;

class MidiLearnServiceTest {
    private Consumer<MidiMessage> listener;
    private boolean closed;
    private long now;
    private MidiLearnService service;

    @BeforeEach
    void setUp() {
        listener = null;
        closed = false;
        now = 0;
        service = new MidiLearnService((device, l) -> {
            if (!device.equals("dev")) {
                return Optional.empty();
            }
            listener = l;
            return Optional.of(() -> closed = true);
        }, () -> now);
    }

    @Test
    void learnsWhatTheDeviceSends() {
        assertTrue(service.start("dev"));
        listener.accept(new MidiMessage(0x90, 94, 127));
        listener.accept(new MidiMessage(0xB0, 7, 20));
        listener.accept(new MidiMessage(0xB0, 7, 90));

        var learned = service.poll("dev").orElseThrow();

        assertEquals(2, learned.size());
        assertEquals("note:0:94", learned.get(0).key());
        assertEquals("button", learned.get(0).kind());
        assertEquals(90, learned.get(1).lastValue());
    }

    @Test
    void twoStartsAtOnceLeaveTheSessionTheDeviceFeeds() throws Exception {
        var current = new java.util.concurrent.atomic.AtomicReference<Consumer<MidiMessage>>();
        var firstInside = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var racing = new MidiLearnService((device, l) -> {
            current.set(l); // like the provider: the newest learner is the one fed
            if (calls.incrementAndGet() == 1) {
                firstInside.countDown();
                try {
                    release.await(5, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return Optional.of(() -> current.compareAndSet(l, null));
        }, () -> now);

        var first = new Thread(() -> racing.start("dev"));
        first.start();
        firstInside.await(5, java.util.concurrent.TimeUnit.SECONDS);
        var second = new Thread(() -> racing.start("dev"));
        second.start();
        second.join(300); // finishes, or waits for the first start
        release.countDown();
        first.join(5000);
        second.join(5000);

        current.get().accept(new MidiMessage(0x90, 94, 127));
        assertEquals(1, racing.poll("dev").orElseThrow().size());
    }

    @Test
    void anUnknownDeviceCannotLearn() {
        assertFalse(service.start("other"));
    }

    @Test
    void stoppingStopsListening() {
        service.start("dev");
        service.stop("dev");

        assertTrue(closed);
        assertTrue(service.poll("dev").isEmpty(), "no session: the builder knows learning stopped");
    }

    @Test
    void aSessionNobodyPollsEnds() {
        service.start("dev");
        now = MidiLearnService.IDLE_NANOS + 1;
        listener.accept(new MidiMessage(0x90, 1, 127));

        assertTrue(closed, "a builder that went away stops the session");
    }
}
