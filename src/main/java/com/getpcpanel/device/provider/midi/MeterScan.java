package com.getpcpanel.device.provider.midi;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.getpcpanel.util.concurrent.ShortPause;

/**
 * Fills the meters of a device that lights one LED of a meter at a time: sends the message of each lit LED in turn, so
 * fast that they look lit together. A thread does so only while a meter has several LEDs lit.
 */
final class MeterScan {
    /** Per LED: 8 LEDs go round about 90 times a second. On an X-TOUCH ONE 15 rounds flicker, and 50 still a little. */
    static final int LED_MILLIS = 1;

    private final Consumer<List<byte[]>> transmit;
    private final Consumer<Runnable> starter;
    private final Map<String, List<byte[]>> bars = new HashMap<>();
    /** The LED lit last, of each bar: a bar whose length changes goes on from there, so no LED skips a round. */
    private final Map<String, Integer> at = new HashMap<>();
    private boolean running;

    MeterScan(Consumer<List<byte[]>> transmit, Consumer<Runnable> starter) {
        this.transmit = transmit;
        this.starter = starter;
    }

    /** Shows the LEDs {@code messages} light on meter {@code controlId}; a single message stays as it is. */
    synchronized void show(String controlId, List<byte[]> messages) {
        if (messages.size() > 1) {
            bars.put(controlId, messages);
            if (!running) {
                running = true;
                starter.accept(this::run);
            }
        } else {
            bars.remove(controlId);
            at.remove(controlId);
            transmit.accept(messages);
        }
    }

    synchronized void stop() {
        bars.clear();
        at.clear();
    }

    /** Lights the next LED of every bar; false once there is none. Sent under the lock, so nothing follows a meter's last message. */
    synchronized boolean next() {
        if (bars.isEmpty()) {
            running = false;
            return false;
        }
        bars.forEach((controlId, bar) -> {
            var led = at.getOrDefault(controlId, -1) + 1;
            led = led < bar.size() ? led : 0;
            at.put(controlId, led);
            transmit.accept(List.of(bar.get(led)));
        });
        return true;
    }

    private void run() {
        try (var pause = new ShortPause()) {
            while (next()) {
                pause.millis(LED_MILLIS);
            }
        }
    }
}
