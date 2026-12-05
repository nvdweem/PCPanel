package com.getpcpanel.integration.obs;

import java.util.List;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.obs.command.CommandObsSetSourceVolume;
import com.getpcpanel.integration.volume.choose.ChooseTarget;
import com.getpcpanel.integration.volume.choose.ChooseTargetSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import one.util.streamex.StreamEx;

/** OBS's sources with audio for the choose-app picker, while OBS is connected. */
@ApplicationScoped
public class ObsChooseTargets implements ChooseTargetSource {
    @Inject OBS obs;

    @Override
    public List<ChooseTarget> targets() {
        if (!obs.isConnected()) {
            return List.of();
        }
        return StreamEx.of(obs.getSourcesWithAudio()).<ChooseTarget>map(Source::new).toList();
    }

    @Override
    public boolean owns(Command command) {
        return command instanceof CommandObsSetSourceVolume;
    }

    private record Source(String name) implements ChooseTarget {
        @Override
        public String label() {
            return name;
        }

        @Override
        public String detail() {
            return "OBS";
        }

        @Override
        public boolean controlledBy(Command command) {
            return command instanceof CommandObsSetSourceVolume volume && name.equals(volume.getSourceName());
        }

        @Override
        public Command create(DialCommandParams params) {
            return new CommandObsSetSourceVolume(name, params);
        }
    }
}
