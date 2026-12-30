package com.getpcpanel.util.concurrent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AskedReaderTest {
    private final AtomicLong now = new AtomicLong(1_000_000);
    private AtomicInteger reads;
    private int started;
    private int changes;

    @BeforeEach
    void setUp() {
        reads = new AtomicInteger();
        started = 0;
        changes = 0;
    }

    private AskedReader<Integer> reader(java.util.concurrent.Callable<Integer> read) {
        return new AskedReader<>("test", 1_000, -1, read, now::get, () -> changes++) {
            @Override
            protected void start(Runnable reading) {
                started++;
            }
        };
    }

    @Test
    void readsOnlyWhileAsked() {
        var reader = reader(reads::incrementAndGet);
        assertEquals(0, started, "nothing runs before the first ask");
        assertEquals(-1, reader.get());
        assertEquals(1, started);
        assertTrue(reader.step());
        assertEquals(1, reader.get());

        now.addAndGet(AskedReader.KEEP_MS + 1);
        assertFalse(reader.step(), "unasked for a minute");
        assertEquals(1, reads.get());

        assertEquals(-1, reader.get(), "an old value is not shown again");
        assertTrue(reader.step());
        assertEquals(2, reader.get());
        assertEquals(1, started, "the same thread goes on");
    }

    @Test
    void tellsWhenAReadGivesSomethingElse() {
        var next = new AtomicInteger(5);
        var reader = reader(next::get);
        reader.get();
        reader.step();
        reader.step();
        assertEquals(1, changes, "the second read gave the same");

        next.set(6);
        reader.step();
        assertEquals(2, changes);
    }

    @Test
    void aFailedReadGivesNothing() {
        var reader = reader(() -> {
            throw new IllegalStateException("off");
        });
        reader.get();
        assertTrue(reader.step());
        assertEquals(-1, reader.get());
    }

    @Test
    void theFirstReadCanBeWaitedFor() {
        var reader = new AskedReader<>("test", 1_000, -1, () -> 5);
        assertFalse(reader.awaitFirst(1), "nothing asked");
        reader.get();
        reader.awaitFirst(10_000);
        assertEquals(5, reader.get());
    }
}
