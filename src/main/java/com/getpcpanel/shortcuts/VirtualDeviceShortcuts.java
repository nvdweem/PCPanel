package com.getpcpanel.shortcuts;

import java.util.List;
import java.util.UUID;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.device.command.CommandShowVirtualDevice;
import com.getpcpanel.profile.Save;
import com.getpcpanel.shortcuts.dto.VirtualDeviceShortcutDto;

import lombok.experimental.UtilityClass;
import one.util.streamex.StreamEx;

/** The global shortcut that shows a virtual device, set on Home: an ordinary one among the user's, which the settings show too. */
@UtilityClass
public class VirtualDeviceShortcuts {
    /** Three modifiers, as Ctrl+Alt types characters on many keyboards and Ctrl+Shift belongs to programs. */
    private static final String SUGGESTED = "Ctrl+Shift+Alt+";
    private static final String KEYS = "VBNMKJHGYU";

    public VirtualDeviceShortcutDto of(Save save, String serial) {
        var shortcut = find(save, serial);
        return new VirtualDeviceShortcutDto(shortcut == null ? null : shortcut.id(), shortcut == null ? null : shortcut.keys(), suggested(save),
                shortcut == null ? showing(serial, null) : StreamEx.of(shortcut.pressed().getCommands()).findFirst(command -> shows(command, serial)).map(CommandShowVirtualDevice.class::cast).orElseThrow());
    }

    /**
     * Gives the shortcut that shows this device other keys and another way to show it, or makes it.
     *
     * @param show null leaves the way it shows the device
     */
    public void set(Save save, String serial, String keys, @Nullable CommandShowVirtualDevice show) {
        var present = find(save, serial);
        if (present == null) {
            var pressed = new Commands(List.of(showing(serial, show)), CommandsType.allAtOnce);
            save.setShortcuts(StreamEx.of(save.getShortcuts()).append(new GlobalShortcut(UUID.randomUUID().toString(), keys, pressed, null, "")).toList());
        } else {
            var pressed = show == null ? present.pressed()
                    : new Commands(StreamEx.of(present.pressed().getCommands()).map(command -> shows(command, serial) ? showing(serial, show) : command).toList(), present.pressed().getType());
            replace(save, present, new GlobalShortcut(present.id(), keys, pressed, present.released(), present.device()));
        }
    }

    /** Has no shortcut show this device any more. One that does more keeps the rest. */
    public void remove(Save save, String serial) {
        for (var shortcut = find(save, serial); shortcut != null; shortcut = find(save, serial)) {
            var rest = StreamEx.of(shortcut.pressed().getCommands()).remove(command -> shows(command, serial)).toList();
            var keeps = !rest.isEmpty() || Commands.hasCommands(shortcut.released());
            replace(save, shortcut, keeps
                    ? new GlobalShortcut(shortcut.id(), shortcut.keys(), new Commands(rest, shortcut.pressed().getType()), shortcut.released(), shortcut.device()) : null);
        }
    }

    private void replace(Save save, GlobalShortcut present, @Nullable GlobalShortcut next) {
        save.setShortcuts(StreamEx.of(save.getShortcuts()).map(shortcut -> shortcut.id().equals(present.id()) ? next : shortcut).nonNull().toList());
    }

    @Nullable
    private GlobalShortcut find(Save save, String serial) {
        return StreamEx.of(save.getShortcuts()).findFirst(shortcut -> Commands.cmds(shortcut.pressed()).stream().anyMatch(command -> shows(command, serial))).orElse(null);
    }

    private CommandShowVirtualDevice showing(String serial, @Nullable CommandShowVirtualDevice as) {
        return as == null ? new CommandShowVirtualDevice(serial, null, null, false, null)
                : new CommandShowVirtualDevice(serial, as.getPlace(), as.getSize(), as.isWhileHeld(), as.getSeconds());
    }

    private boolean shows(Command command, String serial) {
        return command instanceof CommandShowVirtualDevice show && serial.equals(show.getDevice());
    }

    private String suggested(Save save) {
        var taken = StreamEx.of(save.getShortcuts()).map(shortcut -> KeyCombo.parse(shortcut.keys()).orElse(null)).nonNull().toSet();
        return StreamEx.of(KEYS.split("")).map(SUGGESTED::concat).findFirst(keys -> !taken.contains(KeyCombo.parse(keys).orElseThrow())).orElse(SUGGESTED + StringUtils.left(KEYS, 1));
    }
}
