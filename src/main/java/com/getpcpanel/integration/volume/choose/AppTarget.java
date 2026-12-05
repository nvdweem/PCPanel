package com.getpcpanel.integration.volume.choose;

import java.util.List;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.platform.AudioApp;

/** An app with sound, which a dial's App volume action controls by its executable name. */
record AppTarget(AudioApp app) implements ChooseTarget {
    static final String PLAYING = "Playing";

    String name() {
        return app.name();
    }

    @Override
    public String label() {
        return app.label();
    }

    @Override
    public String detail() {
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
