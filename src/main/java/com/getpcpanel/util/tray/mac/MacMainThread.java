package com.getpcpanel.util.tray.mac;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.Nullable;

import com.sun.jna.Callback;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;

/**
 * Work for the process's first thread, the only one AppKit's windows may be used on. The menu bar icon runs AppKit's event
 * loop there ({@link MacAppKit#runEventLoop}); while it does, others can hand it something short to do.
 */
public final class MacMainThread {
    /** {@code dispatch_function_t}. */
    public interface Work extends Callback {
        void invoke(Pointer context);
    }

    private static final ConcurrentLinkedQueue<Runnable> waiting = new ConcurrentLinkedQueue<>();
    private static volatile boolean running;
    @Nullable private static Work work; // held: macOS only has the function's address

    private MacMainThread() {
    }

    /** Whether the event loop runs, so that {@link #run} gets work done. */
    public static boolean isAvailable() {
        return running;
    }

    static void setAvailable(boolean available) {
        running = available;
    }

    /**
     * Runs this on the main thread and waits for it, also while the menu bar icon's menu is open. False when the main thread
     * doesn't get to it in time; the work is then dropped and never runs.
     */
    public static boolean run(Runnable action, Duration timeout) throws InterruptedException {
        if (!running) {
            return false;
        }
        var taken = new AtomicBoolean(); // by the main thread, or by the one that gave up waiting
        var done = new CompletableFuture<Void>();
        waiting.add(() -> {
            if (taken.compareAndSet(false, true)) {
                complete(done, action);
            }
        });
        wake();
        try {
            try {
                done.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                if (taken.compareAndSet(false, true)) {
                    return false;
                }
                done.get(); // it has begun
            }
            return true;
        } catch (ExecutionException e) {
            throw new IllegalStateException("Work on the main thread failed", e.getCause());
        }
    }

    private static void complete(CompletableFuture<Void> done, Runnable action) {
        try {
            action.run();
            done.complete(null);
        } catch (Throwable t) { // NOSONAR - it belongs to the one who waits, never to Objective-C
            done.completeExceptionally(t);
        }
    }

    private static synchronized void wake() {
        if (work == null) {
            work = context -> runWaiting();
        }
        var system = NativeLibrary.getInstance("System");
        system.getFunction("dispatch_async_f").invokeVoid(new Object[] { system.getGlobalVariableAddress("_dispatch_main_q"), null, work });
    }

    private static void runWaiting() {
        Runnable next;
        //noinspection NestedAssignment
        while ((next = waiting.poll()) != null) {
            next.run();
        }
    }
}
