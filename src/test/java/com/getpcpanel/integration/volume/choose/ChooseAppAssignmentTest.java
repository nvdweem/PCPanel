package com.getpcpanel.integration.volume.choose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.volume.command.ChooseAppMode;
import com.getpcpanel.integration.volume.command.CommandVolumeDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.command.FocusAppMode;
import com.getpcpanel.integration.volume.platform.AudioApp;
import com.getpcpanel.integration.volume.platform.ISndCtrl.FocusedApp;

class ChooseAppAssignmentTest {
    private static final DialCommandParams INVERTED = new DialCommandParams(true, 5, null);

    private static CommandVolumeProcess app(String... names) {
        return new CommandVolumeProcess(List.of(names), "speakers", true, INVERTED);
    }

    private static Commands dial(Command... commands) {
        return new Commands(List.of(commands), CommandsType.allAtOnce);
    }

    @Test
    void anEmptyDialGetsAnAppVolumeAction() {
        var result = ChooseAppAssignment.apply(null, "game.exe", ChooseAppMode.replace);
        assertTrue(result.changed());
        var action = assertInstanceOf(CommandVolumeProcess.class, result.commands().getCommands().getFirst());
        assertEquals(List.of("game.exe"), action.getProcessName());
        assertSame(action, result.action());
    }

    @Test
    void replaceKeepsTheActionsSettingsAndTheDialsOtherActions() {
        var device = new CommandVolumeDevice("x", false, null);
        var result = ChooseAppAssignment.apply(dial(device, app("old.exe"), app("other.exe")), "game.exe", ChooseAppMode.replace);
        var commands = result.commands().getCommands();
        assertEquals(2, commands.size(), "one App volume action is left");
        assertSame(device, commands.getFirst());
        var action = (CommandVolumeProcess) commands.get(1);
        assertEquals(List.of("game.exe"), action.getProcessName());
        assertEquals("speakers", action.getDevice());
        assertTrue(action.isUnMuteOnVolumeChange());
        assertEquals(INVERTED, action.getDialParams());
    }

    @Test
    void replacingWithTheSameAppChangesNothing() {
        var result = ChooseAppAssignment.apply(dial(app("Game.exe")), "game", ChooseAppMode.replace);
        assertFalse(result.changed());
    }

    @Test
    void addAppendsTheApp() {
        var result = ChooseAppAssignment.apply(dial(app("a.exe")), "b.exe", ChooseAppMode.add);
        assertEquals(List.of("a.exe", "b.exe"), ((CommandVolumeProcess) result.commands().getCommands().getFirst()).getProcessName());
        assertFalse(result.removed());
    }

    @Test
    void addingAnAppAlreadyThereTakesItOff() {
        var result = ChooseAppAssignment.apply(dial(app("a.exe", "b.exe")), "B", ChooseAppMode.add);
        assertTrue(result.removed());
        assertNull(result.action());
        assertEquals(List.of("a.exe"), ((CommandVolumeProcess) result.commands().getCommands().getFirst()).getProcessName());
    }

    @Test
    void takingOffTheLastAppRemovesTheAction() {
        var result = ChooseAppAssignment.apply(dial(app("a.exe")), "a.exe", ChooseAppMode.add);
        assertTrue(result.commands().getCommands().isEmpty());
    }

    /** An integration level, stood in for by a Device volume action on device {@code id}. */
    private record Level(String id) implements ChooseTarget {
        @Override
        public String label() {
            return id;
        }

        @Override
        public String detail() {
            return "Test";
        }

        @Override
        public boolean controlledBy(Command command) {
            return command instanceof CommandVolumeDevice device && id.equals(device.getDeviceId());
        }

        @Override
        public Command create(DialCommandParams params) {
            return new CommandVolumeDevice(id, false, params);
        }
    }

    private static boolean levels(Command command) {
        return command instanceof CommandVolumeDevice;
    }

    @Test
    void replacingWithAnIntegrationLevelSwapsOutTheAppsAndKeepsTheRange() {
        var other = new CommandVolumeDevice("other", false, null);
        var result = ChooseAppAssignment.apply(dial(app("a.exe"), other), new Level("wl"), ChooseAppMode.replace, ChooseAppAssignmentTest::levels);
        var commands = result.commands().getCommands();
        assertEquals(1, commands.size(), "the app and the other level both go");
        var action = assertInstanceOf(CommandVolumeDevice.class, commands.getFirst());
        assertEquals("wl", action.getDeviceId());
        assertEquals(INVERTED, action.getDialParams());
    }

    @Test
    void replacingALevelWithAnAppGivesTheDialAnAppVolumeAction() {
        var result = ChooseAppAssignment.apply(dial(new CommandVolumeDevice("wl", false, INVERTED)),
                new AppTarget(new AudioApp("game.exe", "Game", true)), ChooseAppMode.replace, ChooseAppAssignmentTest::levels);
        var action = assertInstanceOf(CommandVolumeProcess.class, result.commands().getCommands().getFirst());
        assertEquals(List.of("game.exe"), action.getProcessName());
        assertEquals(INVERTED, action.getDialParams());
        assertEquals(1, result.commands().getCommands().size());
    }

    @Test
    void addingALevelGivesItAnActionOfItsOwnAndAddingItAgainTakesItOff() {
        var added = ChooseAppAssignment.apply(dial(app("a.exe")), new Level("wl"), ChooseAppMode.add, ChooseAppAssignmentTest::levels);
        assertEquals(2, added.commands().getCommands().size());
        assertFalse(added.removed());
        assertTrue(ChooseAppAssignment.assigned(added.commands(), new Level("wl")));

        var removed = ChooseAppAssignment.apply(added.commands(), new Level("wl"), ChooseAppMode.add, ChooseAppAssignmentTest::levels);
        assertTrue(removed.removed());
        assertEquals(List.of(added.commands().getCommands().getFirst()), removed.commands().getCommands());
    }

    @Test
    void listsTheAssignedApps() {
        assertEquals(List.of("a", "b", "c"), ChooseAppAssignment.assigned(dial(app("a", "b"), app("b", "c"))));
    }

    private static ChooseAppAssignment.Result focused(Commands dial, String app, FocusAppMode mode) {
        return ChooseAppAssignment.apply(dial, new AppTarget(new AudioApp(app, app, false)), mode, ChooseAppAssignmentTest::levels);
    }

    private static List<String> apps(ChooseAppAssignment.Result result) {
        return ChooseAppAssignment.assigned(result.commands());
    }

    @Test
    void theFocusedAppReplacesIsAddedOrRemovedAsAsked() {
        var dial = dial(app("a.exe"));
        assertEquals(List.of("b.exe"), apps(focused(dial, "b.exe", FocusAppMode.replace)));
        assertEquals(List.of("a.exe", "b.exe"), apps(focused(dial, "b.exe", FocusAppMode.toggle)));
        assertEquals(List.of("a.exe", "b.exe"), apps(focused(dial, "b.exe", FocusAppMode.add)));
        assertEquals(List.of(), apps(focused(dial, "a.exe", FocusAppMode.toggle)));
        assertEquals(List.of(), apps(focused(dial, "A", FocusAppMode.remove)));
        assertEquals(List.of("a.exe"), apps(focused(null, "a.exe", FocusAppMode.add)));
    }

    @Test
    void addingWhatIsThereAndRemovingWhatIsNotChangeNothing() {
        assertFalse(focused(dial(app("a.exe")), "a.exe", FocusAppMode.add).changed());
        assertFalse(focused(dial(app("a.exe")), "b.exe", FocusAppMode.remove).changed());
        assertFalse(focused(null, "b.exe", FocusAppMode.remove).changed());
    }

    @Test
    void anAppIsRemovedFromEveryAppVolumeActionOfTheDial() {
        var result = focused(dial(app("a.exe"), app("b.exe", "c.exe"), app("b.exe")), "b.exe", FocusAppMode.toggle);
        assertTrue(result.removed());
        assertEquals(List.of("a.exe", "c.exe"), apps(result));
        assertEquals(2, result.commands().getCommands().size());
    }

    @Test
    void theFocusedAppGoesByTheNameTheDialHasForIt() {
        var focused = new FocusedApp(new AudioApp("Spotify", "Spotify", true), Set.of("Spotify", "com.spotify.Client"));
        assertEquals("com.spotify.Client", ChooseAppService.named(focused, List.of("firefox", "com.spotify.Client")).name());
        assertEquals("Spotify", ChooseAppService.named(focused, List.of("firefox")).name());
    }

    @Test
    void theFocusedAppIsNamedAsTheAppWithSound() {
        var known = List.of(new AudioApp("Game.exe", "My Game", true));
        assertEquals(known.getFirst(), FocusedApp.of("C:\\Games\\game.exe", known).app());
        assertEquals(new AudioApp("other.exe", "other", false), FocusedApp.of("C:\\Apps\\other.exe", known).app());
        assertNull(FocusedApp.of("", known));
        assertNull(FocusedApp.of(null, known));
    }
}
