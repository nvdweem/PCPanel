package dev.niels.wavelink.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.curve.AmountCurve;

class LevelQueueTest {
    private record Sent(Double level, Boolean mute, CompletableFuture<Object> answer) {
    }

    private List<Sent> sent;
    private LevelQueue sut;
    private boolean answers;
    /** Wave Link's sound: it follows a level only when that differs enough from the level before. */
    private double heard;
    private double level;

    @BeforeEach
    void setUp() {
        sent = new ArrayList<>();
        sut = new LevelQueue();
        answers = true;
        level = heard = 0.05;
    }

    private CompletableFuture<?> waveLink(Double newLevel, Boolean mute) {
        var answer = new CompletableFuture<Object>();
        sent.add(new Sent(newLevel, mute, answer));
        if (newLevel != null) {
            if (Math.abs(newLevel - level) >= 0.001) {
                heard = newLevel;
            }
            level = newLevel;
        }
        if (answers) {
            answer.complete(null);
        }
        return answer;
    }

    private void set(Double newLevel, Boolean mute) {
        sut.set("music", 0.05, newLevel, mute, this::waveLink);
    }

    @Test
    void everyStepOfALogarithmicFaderIsHeardDownAndUp() {
        var curve = new AmountCurve(AmountCurve.LOG_AMOUNT);
        for (var i = 255; i >= -255; i--) {
            var step = curve.apply(Math.abs(i) / 255d);
            set(step, null);
            assertEquals(step, heard, "at " + i);
            assertEquals(step, level);
        }
    }

    @Test
    void aDetourStaysInRangeAndFarFromBothLevels() {
        for (var from = 0; from <= 10_000; from++) {
            for (var step = -14; step <= 14; step++) {
                var to = (from + step) / 10_000d;
                if (step == 0 || to < 0 || to > 1) {
                    continue;
                }
                var detour = LevelQueue.detour(from / 10_000d, to);
                assertTrue(detour >= 0 && detour <= 1 && Math.abs(detour - to) > 0.0015 && Math.abs(detour - from / 10_000d) > 0.0015, from + " " + step);
            }
        }
        assertNull(LevelQueue.detour(0.5, 0.504));
        assertNull(LevelQueue.detour(0.5, 0.5));
    }

    @Test
    void whileOneIsOnItsWayOnlyTheNewestLevelAndMuteFollow() {
        answers = false;
        set(0.5, null);
        set(0.4, true);
        set(0.3, null);
        set(0.2, false);
        assertEquals(1, sent.size());
        sent.getFirst().answer().complete(null);
        assertEquals(2, sent.size());
        assertEquals(0.2, sent.get(1).level());
        assertEquals(false, sent.get(1).mute());
    }

    @Test
    void theMuteGoesWithTheLevelItselfNotWithTheDetour() {
        set(0.0495, true);
        assertEquals(2, sent.size());
        assertNull(sent.get(0).mute());
        assertEquals(true, sent.get(1).mute());
    }

    @Test
    void aDetourIsReportedAsTheLevelItLeadsTo() {
        set(0.0495, null);
        assertEquals(0.0495, sut.reported("music", (double) sent.getFirst().level().floatValue()));
        assertEquals(0.3, sut.reported("music", 0.3));
        assertNull(sut.reported("music", null));
        assertEquals(0.3, sut.reported("other", 0.3));
    }

    @Test
    void aClosedConnectionDoesNotHoldUpTheNextLevel() {
        assertThrows(IllegalStateException.class, () -> sut.set("music", null, 0.4, null, (l, m) -> {
            throw new IllegalStateException("closed");
        }));
        set(0.2, null);
        assertEquals(0.2, heard);
    }
}
