package com.getpcpanel.util.tray.mac;

import java.lang.ref.Reference;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.sun.jna.Callback;
import com.sun.jna.Native;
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

    /** {@code CFRunLoopTimerCallBack}. */
    public interface TimerFired extends Callback {
        void invoke(Pointer timer, Pointer info);
    }

    private static final Duration START_TIMEOUT = Duration.ofSeconds(10);

    private static final ConcurrentLinkedQueue<Runnable> waiting = new ConcurrentLinkedQueue<>();
    private static volatile boolean running;
    private static final List<Predicate<Pointer>> eventTakers = new CopyOnWriteArrayList<>();
    @Nullable private static Work work; // held: macOS only has the function's address

    private MacMainThread() {
    }

    /** Whether the calling thread is the process's first thread. */
    public static boolean isCurrent() {
        return NativeLibrary.getInstance("System").getFunction("pthread_main_np").invokeInt(new Object[0]) == 1;
    }

    /**
     * Runs this on the main thread, for as long as it takes, and gives what it returns: here when this is that thread, else by
     * the run loop waiting there. A native image made with Liberica NIK, and a JVM without {@code -XstartOnFirstThread}, run
     * {@code main} on a thread of its own and leave the first one in such a loop. Throws when no loop takes it.
     *
     * <p>A timer brings it there, not the main dispatch queue: that one stands still while something it runs is busy, and
     * {@link #run} needs it during the event loop.
     */
    public static <T> T hold(Supplier<T> action) throws InterruptedException {
        if (isCurrent()) {
            return action.get();
        }
        var taken = new AtomicBoolean(); // by the main thread, or by the one that gave up waiting
        var started = new CompletableFuture<Void>();
        var done = new CompletableFuture<T>();
        TimerFired fired = (timer, info) -> {
            if (!taken.compareAndSet(false, true)) {
                return;
            }
            started.complete(null);
            // JNA detaches a thread it attached after every callback, one made while the action runs included, and a native
            // image cannot go on with the action after that.
            Native.detach(false);
            try {
                done.complete(action.get());
            } catch (Throwable t) { // NOSONAR - it belongs to the one who waits, never to the run loop
                done.completeExceptionally(t);
            } finally {
                Native.detach(true); // an attached thread can keep the process from ending
            }
        };
        var cf = NativeLibrary.getInstance("CoreFoundation");
        var loop = cf.getFunction("CFRunLoopGetMain").invokePointer(new Object[0]);
        var timer = cf.getFunction("CFRunLoopTimerCreate").invokePointer(new Object[] { null, 0d, 0d, 0L, 0L, fired, null });
        try {
            cf.getFunction("CFRunLoopAddTimer").invokeVoid(new Object[] { loop, timer, cf.getGlobalVariableAddress("kCFRunLoopCommonModes").getPointer(0) });
            cf.getFunction("CFRunLoopWakeUp").invokeVoid(new Object[] { loop });
            try {
                started.get(START_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                if (taken.compareAndSet(false, true)) {
                    throw new IllegalStateException("Nothing runs on the process's first thread", e);
                }
            }
            return done.get();
        } catch (ExecutionException e) {
            throw new IllegalStateException("Work on the main thread failed", e.getCause());
        } finally {
            cf.getFunction("CFRunLoopTimerInvalidate").invokeVoid(new Object[] { timer });
            cf.getFunction("CFRelease").invokeVoid(new Object[] { timer });
            Reference.reachabilityFence(fired); // macOS only has the function's address
        }
    }

    /** Whether the event loop runs, so that {@link #run} gets work done. */
    public static boolean isAvailable() {
        return running;
    }

    static void setAvailable(boolean available) {
        running = available;
    }

    /**
     * Shows every {@code NSEvent} to {@code taker} before AppKit gets it, on the main thread; one it says true to goes no further.
     * Several can take events at the same time, each the ones of its own window.
     */
    public static void takeEvents(Predicate<Pointer> taker) {
        eventTakers.add(taker);
    }

    public static void stopTakingEvents(Predicate<Pointer> taker) {
        eventTakers.remove(taker);
    }

    static boolean takesEvent(Pointer event) {
        return eventTakers.stream().anyMatch(taker -> taker.test(event));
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
