package com.getpcpanel.integration.volume.choose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.volume.command.ChooseAppMode;
import com.getpcpanel.integration.volume.command.CommandVolumeDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;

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

    @Test
    void listsTheAssignedApps() {
        assertEquals(List.of("a", "b", "c"), ChooseAppAssignment.assigned(dial(app("a", "b"), app("b", "c"))));
    }
}
