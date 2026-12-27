package com.getpcpanel.integration.display;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.display.DisplayPower.DisplayInfo;

class QueuedDisplayBrightnessTest {
    private Fake sut;

    @BeforeEach
    void setUp() {
        sut = new Fake();
    }

    @Test
    void aFastTurnWritesOnlyTheNewestLevel() {
        sut.set(List.of(), 0.2f);
        sut.set(List.of(), 0.4f);
        sut.set(List.of(), 0.6f);
        sut.work();

        assertEquals(List.of("a=0.6", "b=0.6"), sut.written);
    }

    @Test
    void aLevelSetWhileWritingIsWrittenNext() {
        sut.set(List.of("a"), 0.2f);
        sut.whileWriting = () -> sut.set(List.of("a"), 0.9f);
        sut.work();

        assertEquals(List.of("a=0.2", "a=0.9"), sut.written);
    }

    @Test
    void theNewestOfAllMonitorsAndOneMonitorWins() {
        sut.set(List.of("a"), 0.1f);
        sut.set(List.of(), 0.5f);
        sut.set(List.of("a"), 0.3f);
        sut.work();

        assertEquals(List.of("a=0.3", "b=0.5"), sut.written);
    }

    @Test
    void aMonitorThatIsNotConnectedIsSkipped() {
        sut.set(List.of("gone", "b"), 0.5f);
        sut.work();

        assertEquals(List.of("b=0.5"), sut.written);
    }

    @Test
    void theLevelIsReadInTheBackground() {
        assertNull(sut.level(List.of()));
        sut.work();

        assertEquals(0.7f, sut.level(List.of()));
        assertEquals(0.8f, sut.level(List.of("b")));
        assertNull(sut.level(List.of("gone")));
    }

    @Test
    void aWrittenLevelIsKnownAtOnceAndNotReadBackRightAway() {
        sut.level(List.of());
        sut.work();
        sut.set(List.of("a"), 0.5f);
        sut.work();
        sut.now += Duration.ofMillis(1500).toNanos();

        assertEquals(0.5f, sut.level(List.of("a")));
        assertEquals(0, sut.tasks.size());

        sut.now += Duration.ofSeconds(1).toNanos();
        sut.level(List.of("a"));
        sut.work();
        assertEquals(0.7f, sut.level(List.of("a")));
    }

    @Test
    void anotherMonitorOfTheSameNameGetsANumber() {
        assertEquals(List.of("Dell", "LG", "Dell (2)", "Dell (3)"), QueuedDisplayBrightness.unique(List.of("Dell", "LG", "Dell", "Dell")));
    }

    private static class Fake extends QueuedDisplayBrightness {
        final List<Runnable> tasks = new ArrayList<>();
        final List<String> written = new ArrayList<>();
        Runnable whileWriting = () -> {
        };
        long now;

        Fake() {
            worker = tasks::add;
            clock = () -> now;
        }

        void work() {
            while (!tasks.isEmpty()) {
                tasks.removeFirst().run();
            }
        }

        @Override
        protected Map<DisplayInfo, Float> read() {
            var result = new LinkedHashMap<DisplayInfo, Float>();
            result.put(new DisplayInfo("a", "A"), 0.7f);
            result.put(new DisplayInfo("b", "B"), 0.8f);
            return result;
        }

        @Override
        protected boolean write(String id, float level) {
            written.add(id + "=" + level);
            var once = whileWriting;
            whileWriting = () -> {
            };
            once.run();
            return true;
        }

        @Override
        protected Duration refreshAfter() {
            return Duration.ofSeconds(1);
        }
    }
}
