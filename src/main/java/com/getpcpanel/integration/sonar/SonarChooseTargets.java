package com.getpcpanel.integration.sonar;

import java.util.List;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.sonar.command.CommandSonarVolume;
import com.getpcpanel.integration.volume.choose.ChooseTarget;
import com.getpcpanel.integration.volume.choose.ChooseTargetSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import one.util.streamex.StreamEx;
import re.walk.sonar.model.SonarChannel;

/** SteelSeries Sonar's channels for the choose-app picker, while Sonar is running. */
@ApplicationScoped
public class SonarChooseTargets implements ChooseTargetSource {
    @Inject SonarService sonar;

    @Override
    public List<ChooseTarget> targets() {
        if (!sonar.isReady()) {
            return List.of();
        }
        return StreamEx.of(SonarChannel.values()).<ChooseTarget>map(Channel::new).toList();
    }

    @Override
    public boolean owns(Command command) {
        return command instanceof CommandSonarVolume;
    }

    private record Channel(SonarChannel channel) implements ChooseTarget {
        @Override
        public String label() {
            return channel.name();
        }

        @Override
        public String detail() {
            return "Sonar";
        }

        @Override
        public boolean controlledBy(Command command) {
            return command instanceof CommandSonarVolume volume && volume.getChannel() == channel;
        }

        @Override
        public Command create(DialCommandParams params) {
            return new CommandSonarVolume(channel, SonarMixSelection.monitoring, false, params);
        }
    }
}
