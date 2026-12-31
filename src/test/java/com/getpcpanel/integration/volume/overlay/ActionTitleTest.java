package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.clipboard.command.CommandSetClipboard;
import com.getpcpanel.integration.keyboard.command.CommandKeystroke;
import com.getpcpanel.integration.keyboard.command.CommandKeystroke.KeystrokeType;
import com.getpcpanel.integration.keyboard.command.CommandMedia;
import com.getpcpanel.integration.keyboard.command.CommandMedia.VolumeButton;
import com.getpcpanel.integration.program.command.CommandRun;
import com.getpcpanel.integration.volume.command.CommandVolumeProcessMute;
import com.getpcpanel.integration.volume.platform.MuteType;

/** The words on the screen for what an action does. */
class ActionTitleTest {
    private static String title(Command command) {
        return ActionTitle.of(command, "serial", 0);
    }

    @Test
    void saysWhatAnActionDoes() {
        assertEquals("Mute Discord · voice", title(new CommandVolumeProcessMute(Set.of("Discord.exe|renderer"), MuteType.toggle)));
        assertEquals("Next track", title(new CommandMedia(VolumeButton.next, List.of(), false)));
        assertEquals("Play / pause Spotify", title(new CommandMedia(VolumeButton.playPause, List.of("Spotify.exe"), false)));
    }

    @Test
    void severalActionsAreOneText() {
        List<Command> two = List.of(new CommandMedia(VolumeButton.next, List.of(), false), new CommandMedia(VolumeButton.stop, List.of(), false));
        assertEquals("Next track + Stop", ActionTitle.of(new Commands(two, CommandsType.allAtOnce), "serial", 0));
        assertEquals("Next track → Stop", ActionTitle.of(new Commands(two, CommandsType.sequential), "serial", 0));
    }

    @Test
    void neverShowsWhatCanBeAPassword() {
        assertFalse(title(new CommandKeystroke(KeystrokeType.TEXT, null, "hunter2")).contains("hunter2"));
        assertFalse(title(new CommandSetClipboard("hunter2")).contains("hunter2"));
        assertFalse(title(new CommandRun("/opt/tool --password hunter2")).contains("hunter2"));
    }
}
