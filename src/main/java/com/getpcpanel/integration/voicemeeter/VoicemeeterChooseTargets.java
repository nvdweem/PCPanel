package com.getpcpanel.integration.voicemeeter;

import java.util.ArrayList;
import java.util.List;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.voicemeeter.Voicemeeter.ControlType;
import com.getpcpanel.integration.voicemeeter.Voicemeeter.DialType;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterBasic;
import com.getpcpanel.integration.volume.choose.ChooseTarget;
import com.getpcpanel.integration.volume.choose.ChooseTargetSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Voicemeeter's strips and buses (their gain) for the choose-app picker, while Voicemeeter is connected. */
@ApplicationScoped
public class VoicemeeterChooseTargets implements ChooseTargetSource {
    @Inject Voicemeeter voicemeeter;

    @Override
    public List<ChooseTarget> targets() {
        if (!voicemeeter.isConnected()) {
            return List.of();
        }
        var result = new ArrayList<ChooseTarget>();
        add(result, ControlType.STRIP, voicemeeter.getNumStrips(), "Strip");
        add(result, ControlType.BUS, voicemeeter.getNumBuses(), "Bus");
        return result;
    }

    private void add(List<ChooseTarget> result, ControlType type, int count, String kind) {
        for (var i = 0; i < count; i++) {
            var label = voicemeeter.readString(voicemeeter.makeParameterString(type, i, "Label"));
            var fallback = kind + " " + (i + 1);
            result.add(new Gain(type, i, StringUtils.isBlank(label) ? fallback : label.strip() + " (" + fallback + ")"));
        }
    }

    @Override
    public boolean owns(Command command) {
        return command instanceof CommandVoiceMeeterBasic;
    }

    private record Gain(ControlType type, int index, String label) implements ChooseTarget {
        @Override
        public String detail() {
            return "Voicemeeter";
        }

        @Override
        public boolean controlledBy(Command command) {
            return command instanceof CommandVoiceMeeterBasic basic && basic.getCt() == type && basic.getIndex() == index && basic.getDt() == DialType.GAIN;
        }

        @Override
        public Command create(DialCommandParams params) {
            return new CommandVoiceMeeterBasic(type, index, DialType.GAIN, params);
        }
    }
}
