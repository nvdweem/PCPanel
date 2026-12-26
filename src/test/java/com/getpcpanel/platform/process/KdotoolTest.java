package com.getpcpanel.platform.process;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.getpcpanel.util.os.CannedProcessHelper;
import com.getpcpanel.util.os.ProcessHelper;

class KdotoolTest {
    @Test
    @Timeout(30)
    void callsNeverOverlap() throws Exception {
        var running = new AtomicInteger();
        var most = new AtomicInteger();
        var processes = new CannedProcessHelper() {
            @Override
            protected String answer(String line) {
                most.accumulateAndGet(running.incrementAndGet(), Math::max);
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                } finally {
                    running.decrementAndGet();
                }
                return "42";
            }
        };

        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = new ArrayList<Future<ProcessHelper.Result>>();
            for (var i = 0; i < 10; i++) {
                results.add(threads.submit(() -> Kdotool.run(processes, Duration.ofSeconds(1), Map.of(), "kdotool", "getactivewindow")));
            }
            for (var result : results) {
                assertEquals("42", result.get().stdout().getFirst());
            }
        }
        assertEquals(1, most.get());
    }
}
