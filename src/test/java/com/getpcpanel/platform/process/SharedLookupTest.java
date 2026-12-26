package com.getpcpanel.platform.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(30)
class SharedLookupTest {
    private static final long LONG = TimeUnit.HOURS.toNanos(1);

    @Test
    void everyoneWhoAsksAtOnceGetsTheOneLookup() throws Exception {
        assertEquals(List.of(Optional.of("window")), askTogether(Optional.of("window")));
    }

    /** A failing tool must not make callers line up to fail one after the other. */
    @Test
    void anEmptyAnswerIsSharedToo() throws Exception {
        assertEquals(List.of(Optional.empty()), askTogether(Optional.empty()));
    }

    /** Twenty callers during one slow lookup; the distinct answers they got, after checking that it ran once. */
    private static List<Optional<String>> askTogether(Optional<String> answer) throws Exception {
        var lookups = new AtomicInteger();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var sut = new SharedLookup<String>(() -> {
            lookups.incrementAndGet();
            started.countDown();
            await(release);
            return answer;
        }, LONG);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = new ArrayList<Future<Optional<String>>>();
            Callable<Optional<String>> ask = sut::get;
            answers.add(threads.submit(ask));
            await(started);
            for (var i = 0; i < 19; i++) {
                answers.add(threads.submit(ask));
            }
            release.countDown();
            var distinct = new ArrayList<Optional<String>>();
            for (var a : answers) {
                if (!distinct.contains(a.get())) {
                    distinct.add(a.get());
                }
            }
            assertEquals(1, lookups.get());
            return distinct;
        }
    }

    @Test
    void anOldAnswerIsLookedUpAgain() {
        var lookups = new AtomicInteger();
        var sut = new SharedLookup<>(() -> Optional.of(lookups.incrementAndGet()), 0);

        assertEquals(Optional.of(1), sut.get());
        assertEquals(Optional.of(2), sut.get());
    }

    @Test
    void aLookupThatThrowsDoesNotBlockTheNext() {
        var lookups = new AtomicInteger();
        var sut = new SharedLookup<>(() -> {
            if (lookups.incrementAndGet() == 1) {
                throw new IllegalStateException("first");
            }
            return Optional.of("window");
        }, LONG);

        assertThrows(IllegalStateException.class, sut::get);
        assertEquals(Optional.of("window"), sut.get());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(20, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
