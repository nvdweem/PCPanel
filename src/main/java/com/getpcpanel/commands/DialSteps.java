package com.getpcpanel.commands;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.LevelReadable;

/**
 * The steps a control that sends steps turned, and what they do to an action with a level: the level moves by the
 * action's own change per step, from the level its target has now (when the action can read it) or else from the level
 * it set last. The very first step of an action that cannot read its level starts at the bottom, so nothing suddenly
 * gets loud or bright. One reading gives each action one level, however often the action asks.
 */
public record DialSteps(String serial, int knob, int ticks, Map<Command, Float> levels) {
    /** How long a level set by a step wins over the level read back, which can lag behind a set it has not seen yet. */
    static final long READ_BACK_MS = 1000;
    /** The level each control's actions were set to by steps, and when. */
    private static final Map<String, Mark> LAST = new ConcurrentHashMap<>();

    public DialSteps(String serial, int knob, int ticks) {
        this(serial, knob, ticks, new ConcurrentHashMap<>());
    }

    DialSteps plus(int more) {
        return new DialSteps(serial, knob, ticks + more);
    }

    /** The level (0..1) these steps move {@code cmd} to, which only an action that asks for a level asks for; null for anything else. */
    @Nullable
    Float level(@Nullable Command cmd) {
        if (!(cmd instanceof DialAction action)) {
            return null;
        }
        var params = action.getDialParams() == null ? DialAction.DialCommandParams.DEFAULT : action.getDialParams();
        return levels.computeIfAbsent(cmd, c -> step(c, params));
    }

    private float step(Command cmd, DialAction.DialCommandParams params) {
        var key = serial + '|' + knob + '|' + cmd.getClass().getName() + '|' + cmd;
        var now = System.currentTimeMillis();
        var last = LAST.get(key);
        Float base = last != null && now - last.at() < READ_BACK_MS ? Float.valueOf(last.level()) : null;
        if (base == null && cmd instanceof LevelReadable readable) {
            base = readable.readLevel(serial, knob);
        }
        if (base == null) {
            base = last == null ? 0f : last.level();
        }
        var change = ticks * params.stepNonNull() / 100f * (params.invert() ? -1 : 1);
        var level = Math.clamp(base + change, 0f, 1f);
        LAST.put(key, new Mark(level, now));
        return level;
    }

    private record Mark(float level, long at) {
    }
}
