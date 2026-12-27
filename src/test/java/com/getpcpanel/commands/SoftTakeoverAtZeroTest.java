package com.getpcpanel.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.LevelReadable;
import com.getpcpanel.commands.curve.Curve;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

/** A motor fader the device holds at 0 while its app is muted, with "No volume jumps" off. */
class SoftTakeoverAtZeroTest {
    private static final int FADER = 4;
    private SoftTakeover takeover;
    private Level spotify;
    private Commands commands;

    @BeforeEach
    void setUp() {
        takeover = new SoftTakeover();
        takeover.save = Mockito.mock(SaveService.class);
        Mockito.when(takeover.save.get()).thenReturn(new Save());
        spotify = new Level(0.64f);
        commands = new Commands(List.of(spotify, new Other()), null);
    }

    /** What runs with the fader at {@code percent}. */
    private int runs(int percent) {
        return takeover.filter("S", FADER, commands, new DialValue(null, Curve.LINEAR, Math.round(percent * 2.55f)), false).allowed().getCommands().size();
    }

    @Test
    void pushedUpItDoesNothingUntilItPassesTheLevel() {
        takeover.putAtZero("S", FADER);
        assertEquals(0, runs(5));
        assertEquals(0, runs(60));
        assertEquals(2, runs(70), "it jumped past the level");
        assertEquals(2, runs(30), "from there it sets the volume");
    }

    @Test
    void letGoAndPutBackItStartsOver() {
        takeover.putAtZero("S", FADER);
        assertEquals(2, runs(64));
        takeover.putAtZero("S", FADER);
        assertEquals(0, runs(30));
    }

    @Test
    void aSilentLevelIsPassedAtOnce() {
        spotify.level = 0;
        takeover.putAtZero("S", FADER);
        assertEquals(2, runs(20));
    }

    @Test
    void backAtTheLevelTheSettingDecidesAgain() {
        takeover.putAtZero("S", FADER);
        assertFalse(runs(20) > 0);
        takeover.backAtLevel("S", FADER);
        assertTrue(runs(20) > 0);
    }

    @Test
    void anActionThatUnmutesTakesOverAsSoonAsTheFaderLeaves0() {
        spotify.unmutes = true;
        takeover.putAtZero("S", FADER);
        assertEquals(0, runs(1), "still at 0");
        assertEquals(2, runs(10));
        assertEquals(2, runs(30), "from there it sets the volume");
        takeover.putAtZero("S", FADER);
        assertEquals(0, runs(0), "muted again");
        assertEquals(2, runs(10));
    }

    private static final class Level extends Command implements DialAction, LevelReadable {
        private float level;
        private boolean unmutes;

        @Override
        public boolean unmutesOnChange() {
            return unmutes;
        }

        Level(float level) {
            this.level = level;
        }

        @Override public void execute(DialActionParameters context) { }
        @Override public DialCommandParams getDialParams() { return DialCommandParams.DEFAULT; }
        @Override public String buildLabel() { return "level"; }
        @Override @Nullable public Float readLevel() { return level; }
    }

    private static final class Other extends Command implements DialAction {
        @Override public void execute(DialActionParameters context) { }
        @Override public DialCommandParams getDialParams() { return DialCommandParams.DEFAULT; }
        @Override public String buildLabel() { return "other"; }
    }
}
