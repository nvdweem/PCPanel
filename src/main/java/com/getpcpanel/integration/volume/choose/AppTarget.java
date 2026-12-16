package com.getpcpanel.integration.volume.choose;

import java.util.List;
import java.util.Locale;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.AudioApp;

/** An app with sound, or one process role of it, which a dial's App volume action controls by that name. */
record AppTarget(AudioApp app) implements ChooseTarget {
    static final String PLAYING = "Playing";

    String name() {
        return app.name();
    }

    @Override
    public String label() {
        return app.label();
    }

    /** The process role for one of an app's roles ({@code VOICE} for Discord's), else whether it plays. */
    @Override
    public String detail() {
        var ref = AppRef.parse(app.name());
        if (ref.role() != null) {
            return AppRef.roleLabel(ref.name(), ref.role()).toUpperCase(Locale.ROOT);
        }
        return app.playing() ? PLAYING : "";
    }

    @Override
    public boolean controlledBy(Command command) {
        return command instanceof CommandVolumeProcess process && process.getProcessName() != null
                && process.getProcessName().stream().anyMatch(name -> ChooseAppAssignment.same(name, app.name()));
    }

    @Override
    public Command create(DialCommandParams params) {
        return new CommandVolumeProcess(List.of(app.name()), "", false, params);
    }
}
