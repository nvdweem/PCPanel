package com.getpcpanel.commands;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.LevelReadable;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.VirtualDevices;
import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * "No volume jumps": a knob or slider whose target was changed somewhere else (the Windows mixer, the app itself)
 * leaves it alone until the control reaches that level, instead of snapping it to the control's position. Applies to
 * actions that can read their target's level back ({@link LevelReadable}); sliders and knobs are switched separately.
 * See {@link Pickup} for the rule.
 */
@Log4j2
@ApplicationScoped
public class SoftTakeover {
    @Inject SaveService save;
    @Inject DeviceHolder devices;

    private final Map<Key, Slot> pickups = new ConcurrentHashMap<>();
    /** Actions put on a control that wait for it to reach their target's level, whether or not the setting is on. */
    private final Map<ControlKey, Command> required = new ConcurrentHashMap<>();

    /**
     * Motor faders put at 0 while their target is muted ({@code OutputSetting.zeroWhenMuted}), which leave it alone until they
     * reach its level or unmute it; true until the first reading after it was put there.
     */
    private final Map<ControlKey, Boolean> zeroed = new ConcurrentHashMap<>();

    /** What a control may run now, and the level it has to reach first when an action is held back. */
    public record Result(Commands allowed, @Nullable Waiting waiting) {
    }

    /**
     * A held-back action's target level and where the control sits now, both 0..1 (after the control's curve and trim),
     * and the raw control position (0..255) at which the control would reach that level.
     */
    public record Waiting(float current, float control, int position) {
    }

    /**
     * Splits a control's actions into those that may run for this reading and those still waiting for the control
     * to reach their target. The startup sync ({@code initial}) is never held back; it only records what it sets.
     */
    public Result filter(String serial, int knob, Commands commands, DialValue dial, boolean initial) {
        var control = new ControlKey(serial, knob);
        var forced = required.get(control);
        var enabled = enabledFor(serial, knob);
        var fromZero = zeroed.replace(control, false);
        var atZero = fromZero != null;
        if (!enabled && forced == null && !atZero) {
            return new Result(commands, null);
        }
        var now = System.currentTimeMillis();
        var allowed = new ArrayList<Command>();
        Waiting waiting = null;
        var reached = false;
        var list = commands.getCommands();
        for (var i = 0; i < list.size(); i++) {
            var cmd = list.get(i);
            var isForced = cmd == forced;
            if (!(cmd instanceof LevelReadable readable) || !(cmd instanceof DialAction) || (!enabled && !isForced && !atZero)) {
                allowed.add(cmd);
                continue;
            }
            var target = dial.getValue(cmd, 0, 1);
            var pickup = pickups.compute(new Key(serial, knob, i), (k, slot) -> slot != null && slot.owner() == cmd ? slot : new Slot(cmd, newPickup(isForced))).pickup();
            if (Boolean.TRUE.equals(fromZero)) {
                pickup.armFrom(dial.settings().calcValue(cmd, 0, 0, 1));
            }
            if (initial) {
                pickup.set(target, now);
                allowed.add(cmd);
                required.remove(control, cmd);
                continue;
            }
            if (atZero && target > Pickup.WINDOW && readable.unmutesOnChange()) { // up from 0 it unmutes, as quiet as the fader stands
                pickup.set(target, now);
                allowed.add(cmd);
                required.remove(control, cmd);
                reached = true;
                continue;
            }
            var current = readable.readLevel(serial, knob);
            if (pickup.allow(target, current, now, readable.levelTarget(serial, knob))) {
                allowed.add(cmd);
                required.remove(control, cmd); // picked up: from here on the setting decides again
                reached = true;
            } else if (waiting == null && current != null) {
                waiting = new Waiting(current, target, positionFor(dial, cmd, current));
            }
        }
        if (atZero && waiting != null && !reached) {
            return new Result(new Commands(List.of(), commands.getType()), waiting); // on its way up from 0 the fader does nothing at all
        }
        if (allowed.size() == list.size()) {
            return new Result(commands, waiting);
        }
        return new Result(new Commands(allowed, commands.getType()), waiting);
    }

    /**
     * Makes {@code cmd}, just put on this control, leave its target alone until the control reaches the target's
     * level, whether or not "No volume jumps" is on for the control: after choosing what a knob controls, the knob
     * stands wherever the choosing left it.
     */
    public void requirePickup(String serial, int knob, Command cmd) {
        required.put(new ControlKey(serial, knob), cmd);
    }

    /**
     * The device holds this control's motor fader at 0 while its target is muted: pushed up, it leaves the target alone
     * until it reaches the target's level, whether or not "No volume jumps" is on for the control. An action that unmutes
     * when its level changes ({@link LevelReadable#unmutesOnChange}) takes over as soon as the fader leaves 0.
     */
    public void putAtZero(String serial, int knob) {
        zeroed.put(new ControlKey(serial, knob), true);
    }

    /** The fader stands for its target's level again. */
    public void backAtLevel(String serial, int knob) {
        zeroed.remove(new ControlKey(serial, knob));
    }

    private static Pickup newPickup(boolean armed) {
        var pickup = new Pickup();
        if (armed) {
            pickup.arm();
        }
        return pickup;
    }

    /**
     * The raw control position (0..255) whose level for {@code cmd} comes closest to {@code level}: where the control has
     * to go, in the units the control and the overlay use, whatever curve, trim or inversion sits in between.
     */
    public static int positionFor(DialValue dial, Command cmd, float level) {
        var best = 0;
        var bestDistance = Float.MAX_VALUE;
        for (var position = 0; position <= 255; position++) {
            var distance = Math.abs(dial.settings().calcValue(cmd, position, 0, 1) - level);
            if (distance < bestDistance) {
                best = position;
                bestDistance = distance;
            }
        }
        return best;
    }

    private boolean enabledFor(String serial, int knob) {
        if (VirtualDevices.isVirtual(serial)) {
            return false; // its controls stand at their target's level, so there is no jump
        }
        var s = save.get();
        if (!s.isSoftTakeoverKnobs() && !s.isSoftTakeoverSliders()) {
            return false;
        }
        var kind = devices.getDevice(serial)
                          .flatMap(d -> d.descriptor().analogInputs().stream().filter(a -> a.index() == knob).findFirst())
                          .map(a -> a.kind())
                          .orElse(AnalogKind.KNOB);
        return kind == AnalogKind.SLIDER ? s.isSoftTakeoverSliders() : s.isSoftTakeoverKnobs();
    }

    private record Key(String serial, int knob, int index) {
    }

    private record ControlKey(String serial, int knob) {
    }

    /** The action instance a pickup belongs to: an edited control gets new instances and so starts fresh. */
    private record Slot(Command owner, Pickup pickup) {
    }
}
