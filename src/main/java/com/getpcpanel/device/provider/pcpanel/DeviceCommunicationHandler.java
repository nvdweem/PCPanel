package com.getpcpanel.device.provider.pcpanel;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.lang3.tuple.Pair;
import org.hid4java.HidDevice;

import javax.annotation.Nullable;

import com.getpcpanel.device.descriptor.AnalogInputSpec;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.DigitalInputSpec;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.Util;
import com.getpcpanel.util.concurrent.AppThreads;

import jakarta.enterprise.event.Event;
import lombok.Setter;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

@Log4j2
public class DeviceCommunicationHandler {
    private static final byte INPUT_CODE_KNOB_CHANGE = 1;
    private static final byte INPUT_CODE_BUTTON_CHANGE = 2;

    private final Event<Object> eventBus;
    private final DeviceScanner deviceScanner;
    private final SaveService saveService;
    private final LightingTrace trace;
    private final String key;
    private final HidDevice device;
    /** How long without a lighting write before the last state is sent again; zero turns that off. */
    private final Duration lightingRefresh;

    private static final int COM_TIMEOUT_MILLIS = 100;
    /**
     * How often an idle writer checks that its device is still connected. Queued output wakes it at once; a removed
     * device is only noticed through this check, since removal does not stop the handler's threads.
     */
    private static final int WRITER_IDLE_CHECK_MILLIS = 1_000;

    private static final int PACKET_LENGTH = 64;
    private static final int FIRST_NON_INITIAL_READS = 20; // Could have been 9 (dials/sliders of the pro) but take 20 to be safe
    private final DeviceDescriptor descriptor;
    private final Map<Integer, AnalogInputSpec> analogByIndex;
    private final int buttonCount;
    private final Set<Integer> buttonIndexes;
    private int readUntilNotInitial = FIRST_NON_INITIAL_READS;

    private final HidOutputQueue output = new HidOutputQueue();
    private final KnobDebouncer debouncer = new KnobDebouncer();
    private final RollingAverageSetter rollingAverageSetter = new RollingAverageSetter();
    private final Map<Integer, Integer> prevSent = new ConcurrentHashMap<>();
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private Thread readerThread;
    private Thread writerThread;

    public DeviceCommunicationHandler(DeviceScanner deviceScanner, SaveService saveService, LightingTrace trace, Event<Object> eventBus, String key, HidDevice device,
            DeviceDescriptor descriptor, Duration lightingRefresh) {
        this.lightingRefresh = lightingRefresh;
        this.deviceScanner = deviceScanner;
        this.saveService = saveService;
        this.trace = trace;
        this.eventBus = eventBus;
        this.key = key;
        this.device = device;
        this.descriptor = descriptor;
        this.analogByIndex = StreamEx.of(descriptor.analogInputs()).toMap(AnalogInputSpec::index, a -> a);
        this.buttonCount = descriptor.digitalInputs().size();
        this.buttonIndexes = StreamEx.of(descriptor.digitalInputs()).map(DigitalInputSpec::index).toSet();
    }

    public void start() {
        readerThread = AppThreads.named("HIDReader " + device.getSerialNumber(), true, this::reader);
        writerThread = AppThreads.named("HIDWriter " + device.getSerialNumber(), true, this::writer);
        // Start the rolling-average worker here (not in its constructor) so it does not publish a
        // reference to this not-yet-constructed handler, and so it only runs once the device is live.
        rollingAverageSetter.setName("HIDRolling " + device.getSerialNumber());
        rollingAverageSetter.setDaemon(true);
        rollingAverageSetter.start();
        readerThread.start();
        writerThread.start();
    }

    public void stopGracefully(long joinTimeoutMs) {
        if (!stopping.compareAndSet(false, true)) {
            return;
        }

        output.clear();
        interruptThread(readerThread);
        interruptThread(writerThread);

        joinThread(readerThread, joinTimeoutMs);
        joinThread(writerThread, joinTimeoutMs);

        debouncer.shutdown();
        rollingAverageSetter.shutdown();

        // hidapi frees the device on close, so it is closed only once no reader or writer can still be inside a call.
        if (stillRunning(readerThread) || stillRunning(writerThread)) {
            log.warn("HID device {} is still in a read or write after {} ms; closing it once that returns", key, joinTimeoutMs);
            AppThreads.named("HIDClose " + key, true, () -> {
                joinThread(readerThread, 0);
                joinThread(writerThread, 0);
                closeDevice();
            }).start();
            return;
        }
        closeDevice();
    }

    /** Whether {@code hid} is the device this handler talks to: the same object, or the same HID path. */
    public boolean isFor(HidDevice hid) {
        return hid == device || Objects.equals(hid.getPath(), device.getPath());
    }

    private static boolean stillRunning(@Nullable Thread thread) {
        return thread != null && thread != Thread.currentThread() && thread.isAlive();
    }

    /**
     * The reader stops its own handler when its device fails ({@link DeviceScanner#handlerFailed}) and returns right
     * after, so it is neither interrupted (the disconnect observers run on it) nor waited for.
     */
    private static void interruptThread(@Nullable Thread thread) {
        if (thread != null && thread != Thread.currentThread()) {
            thread.interrupt();
        }
    }

    private void closeDevice() {
        try {
            device.close();
        } catch (Exception e) {
            log.debug("Error while closing HID device {}", key, e);
        }
    }

    private void joinThread(@Nullable Thread thread, long timeoutMs) {
        if (thread == null || thread == Thread.currentThread()) {
            return;
        }
        try {
            thread.join(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("Interrupted while waiting for {} to stop", thread.getName(), e);
        }
    }

    public void sendMessage(byte[]... data) {
        trace.requested(key, "message", data);
        output.enqueue(data);
    }

    /** Sets the complete LED state; replaces a previous state that has not been written yet. */
    public void sendLighting(byte[]... data) {
        trace.requested(key, "lighting", data);
        output.replaceLighting(data);
    }

    public void reader() {
        while (isConnected()) {
            var moreData = true;
            while (moreData) {
                var data = new byte[PACKET_LENGTH];
                var val = device.read(data, COM_TIMEOUT_MILLIS);
                if (readUntilNotInitial != 0) {
                    readUntilNotInitial--;
                }

                switch (val) {
                    case -1 -> {
                        if (!stopping.get()) {
                            var error = device.getLastErrorMessage();
                            log.error("DCH ERR: {}", error);
                            trace.device(key, "read error, dropping the device: " + error);
                            deviceScanner.handlerFailed(key, this);
                        }
                        return;
                    }
                    case 0 -> {
                        moreData = false;
                        continue;
                    }
                }
                if (!isConnected()) {
                    return;
                }
                interpretInputData(readUntilNotInitial != 0, data);
            }
        }
    }

    private void writer() {
        while (isConnected()) {
            try {
                var reports = output.next(WRITER_IDLE_CHECK_MILLIS);
                if (reports == null) {
                    output.refreshLighting(lightingRefresh);
                } else {
                    try {
                        var results = new int[reports.length];
                        for (var i = 0; i < reports.length; i++) {
                            results[i] = sendMessageReal(reports[i]);
                        }
                        if (trace.enabled()) {
                            var failed = Arrays.stream(results).anyMatch(r -> r < 0);
                            trace.written(key, reports, results, failed ? device.getLastErrorMessage() : null);
                        }
                    } finally {
                        output.written();
                    }
                }
            } catch (InterruptedException e) {
                if (stopping.get()) {
                    return;
                }
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private boolean isConnected() {
        //noinspection ObjectEquality
        return !stopping.get() && deviceScanner.getConnectedDevice(key) == this;
    }

    /** Writes one report; returns hidapi's answer, negative on failure. */
    private int sendMessageReal(byte[] info) {
        if (info.length > PACKET_LENGTH)
            throw new IllegalArgumentException("info cannot be greater than packet_length");
        var message = new byte[PACKET_LENGTH];
        System.arraycopy(info, 0, message, 0, info.length);
        var val = device.write(message, PACKET_LENGTH, (byte) 0);
        if (val >= 0) {
            if (log.isTraceEnabled()) {
                log.trace("> {}: {}", val, Arrays.toString(info));
            }
        } else {
            log.error("{} {}     {}", device.getLastErrorMessage(), val, Arrays.toString(info), new Exception().fillInStackTrace());
        }
        return val;
    }

    void interpretInputData(boolean initial, byte[] data) {
        if (data[0] == INPUT_CODE_KNOB_CHANGE) {
            var knob = data[1] & 0xFF;
            if (!analogByIndex.containsKey(knob)) {
                log.warn("Ignoring a knob report for control {}, which {} doesn't have", knob, key);
                return;
            }
            var value = normalizeAnalog(knob, data[2] & 0xFF);
            try {
                triggerOrDebounce(new KnobRotateEvent(key, knob, value, initial));
            } catch (Throwable ex) {
                // Catch Throwable, not just Exception: a single bad event (e.g. a NoClassDefFoundError
                // in the native image) must never propagate out and kill this reader
                // thread, which would silently brick ALL hardware input for the device.
                log.error("Unable to handle knob rotate", ex);
            }
        } else if (data[0] == INPUT_CODE_BUTTON_CHANGE) {
            var knob = data[1] & 0xFF;
            var value = data[2] & 0xFF;
            if (!buttonIndexes.contains(knob)) {
                log.warn("Ignoring a button report for control {}, which {} doesn't have", knob, key);
                return;
            }
            try {
                triggerEvent(new ButtonPressEvent(key, knob, value == 1));
            } catch (Throwable ex) {
                // See the knob-rotate handler above: never let one event kill the reader thread.
                log.error("Unable to handle button press", ex);
            }
        } else {
            log.error("Invalid Input in DeviceInputListener: {}", Arrays.toString(data));
        }
    }

    private void triggerEvent(KnobRotateEvent o) {
        var delta = saveService.get().getSendOnlyIfDelta();
        var prevSentValue = prevSent.get(o.knob());
        var currentSendValue = o.value();
        if (prevSentValue != null && currentSendValue == prevSentValue) {
            log.trace("Prevent setting same value for {}", o);
        } else if (applyWorkaround(o.knob()) && !atEnd(currentSendValue) && prevSentValue != null && delta != null && prevSentValue - delta <= currentSendValue && currentSendValue <= prevSentValue + delta) {
            log.trace("Prevent setting value within delta for {}", o);
        } else {
            prevSent.put(o.knob(), currentSendValue);
            log.debug("< {}", o);
            eventBus.fire(o);
        }
    }

    /**
     * Normalizes a raw analog reading to the canonical 0-255 domain using the input's source range
     * from the descriptor (PCPanel RGB reports 0-100; Mini/Pro report 0-255). This is the provider
     * edge that replaces the old {@code if PCPANEL_RGB} remap in InputInterpreter.
     */
    private int normalizeAnalog(int index, int raw) {
        var spec = analogByIndex.get(index);
        if (spec == null || (spec.sourceMin() == 0 && spec.sourceMax() == 255)) {
            return raw;
        }
        return Util.map(raw, spec.sourceMin(), spec.sourceMax(), 0, 255);
    }

    /** Either end of a control's travel, which always counts: a small last step would otherwise leave it short of 0 or 100%. */
    private static boolean atEnd(int value) {
        return value <= 0 || value >= 255;
    }

    private boolean applyWorkaround(int knob) {
        return !saveService.get().isWorkaroundsOnlySliders() || knob >= buttonCount;
    }

    private void triggerEvent(ButtonPressEvent o) {
        log.debug("< {}", o);
        eventBus.fire(o);
    }

    private void triggerOrDebounce(KnobRotateEvent event) {
        if (applyWorkaround(event.knob())) {
            var delay = saveService.get().getPreventSliderTwitchDelay();
            var rolling = saveService.get().getSliderRollingAverage();
            if (delay != null && delay != 0) {
                debouncer.debounce(event, delay);
            } else if (rolling != null && rolling != 0) {
                rollingAverageSetter.setKnob(event, rolling);
            } else {
                triggerEvent(event);
            }
        } else {
            triggerEvent(event);
        }
    }

    /** True once every message and lighting state handed to this device has been written to it. */
    public boolean isOutputIdle() {
        return output.isIdle();
    }

    /** A knob's new position; {@code ticks} the steps a control that sends steps turned (negative downwards), else null. */
    public record KnobRotateEvent(String serialNum, int knob, int value, boolean initial, @Nullable Integer ticks) {
        public KnobRotateEvent(String serialNum, int knob, int value, boolean initial) {
            this(serialNum, knob, value, initial, null);
        }
    }

    public record ButtonPressEvent(String serialNum, int button, boolean pressed) {
    }

    private class KnobDebouncer {
        private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        private final Map<Integer, Pair<Deque<KnobRotateEvent>, Future<?>>> delayedMap = new ConcurrentHashMap<>();

        public void debounce(KnobRotateEvent event, long delay) {
            var prev = cancel(event.knob());
            prev.add(event);
            if (prev.size() == 1) {
                // Initial event, just send
                triggerEvent(event);
                delayedMap.put(event.knob(), Pair.of(new ArrayDeque<>(List.of(event)), null));
            } else if (prev.size() == 2) {
                // Any first event after initial or after debounce, delay this
                schedule(prev, event, delay);
                log.trace("Initial: {}", prev);
            } else if (prev.size() == 3) {
                // Second actual event after debounce, see if we are twitching
                var prevEvent = prev.removeFirst();
                if (prevEvent.value() != event.value()) { // We are not twitching
                    triggerEvent(prevEvent); // Trigger the previous
                    schedule(prev, event, delay); // Delay the current
                    log.trace("Trigger and go: {}", prev);
                } else {
                    prev.removeFirst(); // Remove the twitch
                    delayedMap.put(event.knob(), Pair.of(prev, null));
                    log.debug("Twitch canceled: {}", prev);
                }
            }
        }

        private Deque<KnobRotateEvent> cancel(int knob) {
            var prev = delayedMap.remove(knob);
            if (prev == null) {
                return new ArrayDeque<>();
            } else {
                if (prev.getRight() != null) {
                    prev.getRight().cancel(true);
                }
                return prev.getLeft();
            }
        }

        private void schedule(Deque<KnobRotateEvent> prevs, KnobRotateEvent event, long delay) {
            delayedMap.put(event.knob, Pair.of(prevs, scheduler.schedule(() -> {
                try {
                    triggerEvent(event);
                } finally {
                    delayedMap.put(event.knob(), Pair.of(new ArrayDeque<>(List.of(event)), null));
                }
            }, delay, TimeUnit.MILLISECONDS)));
        }

        public void shutdown() {
            scheduler.shutdownNow();
        }
    }

    @SuppressWarnings("SynchronizationOnLocalVariableOrMethodParameter")
    private class RollingAverageSetter extends Thread {
        private final Map<Integer, Deque<Pair<Long, Integer>>> targets = new ConcurrentHashMap<>();
        private final Object wakeLock = new Object();
        @Setter private Integer rollWindowMs;
        private volatile boolean running = true;

        public void setKnob(KnobRotateEvent knob, Integer rollWindowMs) {
            this.rollWindowMs = rollWindowMs;
            var target = targets.computeIfAbsent(knob.knob(), ignoredKnob -> new ArrayDeque<>());
            synchronized (target) {
                if (knob.initial()) {
                    triggerEvent(knob);
                    target.clear();
                }
                target.add(Pair.of(System.currentTimeMillis(), knob.value()));
            }
            synchronized (wakeLock) {
                wakeLock.notifyAll();
            }
        }

        @Override
        public void run() {
            while (running) {
                // Park while there is nothing to roll: every knob has settled on its last value (already sent) or
                // none has moved yet. setKnob adds a value before it notifies under wakeLock, so a value added while
                // this checks is either seen by the check or wakes the wait.
                synchronized (wakeLock) {
                    while (running && !rolling()) {
                        try {
                            wakeLock.wait();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
                if (!running) {
                    return;
                }

                // targets is a ConcurrentHashMap and each knob's deque is guarded individually (see
                // setKnob/handleRoll), so iterating here needs no map-wide lock — nothing else holds one.
                targets.forEach((knob, values) -> {
                    try {
                        handleRoll(knob, values);
                    } catch (Throwable t) {
                        // As in the reader: an observer that fails must not end this thread and, with it, the input.
                        log.error("Unable to handle the rolling average of knob {}", knob, t);
                    }
                });

                try {
                    //noinspection BusyWait
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    log.error("Unable to sleep, stopping rolling average setter", e);
                    return;
                }
            }
        }

        /** Whether a knob still has values to average: one holding a single value has sent it and settled. */
        private boolean rolling() {
            for (var timeToValue : targets.values()) {
                synchronized (timeToValue) {
                    if (timeToValue.size() > 1) {
                        return true;
                    }
                }
            }
            return false;
        }

        private void handleRoll(Integer knob, Deque<Pair<Long, Integer>> timeToValue) {
            synchronized (timeToValue) {
                if (timeToValue.size() <= 1) {
                    return;
                }
                removeAllPassedButLast(timeToValue);
                var send = calcRolling(timeToValue);
                triggerEvent(new KnobRotateEvent(key, knob, send, false));
            }
        }

        private Integer calcRolling(Deque<Pair<Long, Integer>> timeToValue) {
            if (timeToValue.size() == 1) {
                return timeToValue.getFirst().getRight();
            }

            var count = 0L;
            var sum = 0d;
            var now = System.currentTimeMillis();
            var prevStamp = now - rollWindowMs;
            Integer prevValue = null;
            for (var entry : timeToValue) {
                if (prevValue != null) {
                    var weight = entry.getLeft() - prevStamp;
                    count += weight;
                    sum += weight * prevValue;

                    prevStamp = entry.getLeft();
                }

                prevValue = entry.getRight();
            }

            if (prevValue != null) {
                var weight = now - prevStamp;
                count += weight;
                sum += weight * prevValue;
            }

            //noinspection NumericCastThatLosesPrecision
            return (int) (sum / count);
        }

        private void removeAllPassedButLast(Deque<Pair<Long, Integer>> timeToValue) {
            var now = System.currentTimeMillis();
            while (timeToValue.size() > 1) {
                var first = timeToValue.removeFirst();
                var second = timeToValue.getFirst();
                if (second.getLeft() >= now - rollWindowMs) {
                    timeToValue.addFirst(first);
                    return;
                }
            }
        }

        public void shutdown() {
            running = false;
            synchronized (wakeLock) {
                wakeLock.notifyAll();
            }
        }
    }
}
