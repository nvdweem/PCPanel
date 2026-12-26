package com.getpcpanel.integration.wavelink;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.volume.choose.ChooseTarget;
import com.getpcpanel.integration.volume.choose.ChooseTargetSource;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkChangeLevel;
import com.getpcpanel.integration.wavelink.command.WaveLinkCommandTarget;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Wave Link's channels and mixes for the choose-app picker, while Wave Link is connected. */
@ApplicationScoped
public class WaveLinkChooseTargets implements ChooseTargetSource {
    @Inject WaveLinkService waveLink;

    @Override
    public List<ChooseTarget> targets() {
        if (!waveLink.isReady()) {
            return List.of();
        }
        var result = new ArrayList<ChooseTarget>();
        waveLink.getChannels().values().forEach(c -> result.add(channel(c.id(), c.name())));
        waveLink.getMixes().values().forEach(m -> result.add(new Level(WaveLinkCommandTarget.MixMaster, m.id(), name(m.name(), m.id()), "Wave Link mix")));
        return result;
    }

    @Override
    public @Nullable ChooseTarget levelOf(String app) {
        return waveLink.channelOf(app).map(id -> channel(id, waveLink.nameForId(id))).orElse(null);
    }

    private static ChooseTarget channel(String id, @Nullable String name) {
        return new Level(WaveLinkCommandTarget.Channel, id, name(name, id), "Wave Link");
    }

    @Override
    public boolean owns(Command command) {
        return command instanceof CommandWaveLinkChangeLevel;
    }

    private static String name(@Nullable String name, String id) {
        return StringUtils.defaultIfBlank(name, id);
    }

    private record Level(WaveLinkCommandTarget type, String id, String label, String detail) implements ChooseTarget {
        @Override
        public boolean controlledBy(Command command) {
            return command instanceof CommandWaveLinkChangeLevel level && level.getCommandType() == type && id.equals(level.getId1());
        }

        @Override
        public Command create(DialCommandParams params) {
            return new CommandWaveLinkChangeLevel(type, id, null, params);
        }
    }
}
