package com.getpcpanel.platform.process;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.annotation.Nullable;

/**
 * A slow lookup that runs once for everyone who asks at the same time, and whose answer, an empty one included, is
 * reused for a moment after. Callers never line up for a lookup of their own: they wait for the one that is running.
 */
final class SharedLookup<T> {
    private final Supplier<Optional<T>> lookup;
    private final long reuseNanos;
    private final AtomicReference<CompletableFuture<Optional<T>>> running = new AtomicReference<>();
    private volatile @Nullable Answer<T> last;

    SharedLookup(Supplier<Optional<T>> lookup, long reuseNanos) {
        this.lookup = lookup;
        this.reuseNanos = reuseNanos;
    }

    Optional<T> get() {
        var recent = recent();
        if (recent != null) {
            return recent.value();
        }
        var mine = new CompletableFuture<Optional<T>>();
        var other = running.compareAndExchange(null, mine);
        if (other != null) {
            return other.join();
        }
        try {
            recent = recent(); // One may have finished between the first check and claiming the lookup.
            var value = recent != null ? recent.value() : lookup.get();
            if (recent == null) {
                last = new Answer<>(value, System.nanoTime());
            }
            mine.complete(value);
            return value;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            running.set(null);
        }
    }

    /** The next one to ask gets a new answer. */
    void forget() {
        last = null;
    }

    private @Nullable Answer<T> recent() {
        var answer = last;
        return answer != null && System.nanoTime() - answer.at() < reuseNanos ? answer : null;
    }

    private record Answer<T>(Optional<T> value, long at) {
    }
}
