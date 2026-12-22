package com.getpcpanel.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Steps on an action with a value of its own")
class ValueStepsTest {
    private String serial = "";

    @BeforeEach
    void newDevice() {
        serial = UUID.randomUUID().toString();
    }

    private record Output(@Nullable Double getMin, @Nullable Double getMax, @Nullable Double getStepValue, @Nullable Boolean getWrap) implements SteppedOutput {
        Output(@Nullable Double min, @Nullable Double max, @Nullable Double step) {
            this(min, max, step, null);
        }

        @Override
        @Nullable
        public String readingKey() {
            return null;
        }

        @Override
        public String sentKey() {
            return "test|target";
        }
    }

    @Test
    @DisplayName("reading nothing, the first step sends the lowest value and the next go on from the value sent")
    void goesOnFromTheValueSent() {
        var output = new Output(0d, 254d, 5d);
        assertEquals(0d, ValueSteps.next(serial, 1, output, 1));
        assertEquals(10d, ValueSteps.next(serial, 1, output, 2));
        assertEquals(5d, ValueSteps.next(serial, 1, output, -1));
        assertEquals(5d, ValueSteps.lastSent(serial, 1, "test|target"));
    }

    @Test
    @DisplayName("it stays between the lowest and the highest value, and steps a fiftieth of the range without a change per step")
    void staysInRange() {
        var output = new Output(1d, 0d, null);
        ValueSteps.next(serial, 2, output, 1);
        assertEquals(0.02d, ValueSteps.next(serial, 2, output, 1), 1e-9);
        assertEquals(1d, ValueSteps.next(serial, 2, output, 100));
    }

    @Test
    @DisplayName("with wrap around, after the highest value comes the lowest, and before the lowest the highest")
    void wrapsAround() {
        var output = new Output(0d, 360d, 10d, true);
        ValueSteps.next(serial, 3, output, 1); // 0
        assertEquals(350d, ValueSteps.next(serial, 3, output, 35));
        assertEquals(360d, ValueSteps.next(serial, 3, output, 2));
        assertEquals(0d, ValueSteps.next(serial, 3, output, 1));
        assertEquals(360d, ValueSteps.next(serial, 3, output, -1));
    }
}
