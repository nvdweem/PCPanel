package com.getpcpanel.device.feedback;

import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/** Which dials and sliders were turned just now, and which was turned last. */
@ApplicationScoped
public class MovedControls {
    /** How long after its last turn a control still counts as being moved. */
    static final long MOVED_MS = 1_000;

    LongSupplier clock = System::currentTimeMillis;
    private final Map<Key, Long> movedAt = new ConcurrentHashMap<>();
    private final Map<String, Integer> last = new ConcurrentHashMap<>();

    private record Key(String serial, int control) {
    }

    void onTurn(@Observes KnobRotateEvent event) {
        if (!event.initial()) {
            movedAt.put(new Key(event.serialNum(), event.knob()), clock.getAsLong());
            last.put(event.serialNum(), event.knob());
        }
    }

    public boolean moved(String serial, int control) {
        var at = movedAt.get(new Key(serial, control));
        return at != null && clock.getAsLong() - at < MOVED_MS;
    }

    /** The control of device {@code serial} that was turned last since PCPanel started. */
    public OptionalInt last(String serial) {
        var control = last.get(serial);
        return control == null ? OptionalInt.empty() : OptionalInt.of(control);
    }
}
