package com.getpcpanel.integration.volume.mutecolor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.LightingConfig;

import io.quarkus.arc.All;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Whether what a control controls is muted. A blank target (or {@link LightingConfig#LEGACY_FOLLOW_TARGET}) follows the
 * control's own actions, any other names a device, app or state one of the {@link MuteStateResolver}s knows.
 */
@Log4j2
@ApplicationScoped
public class MuteStates {
    @Inject BaseLayerService baseLayer;
    @Inject @All List<MuteStateResolver> resolvers;

    /**
     * Per control the actions its mute follows: its dial's and its button's together, so a control with only a mute
     * button counts as a volume dial does, in the active bank and with the base layer filling in.
     */
    public Map<Integer, Commands> followed(String serial, Profile profile) {
        var merged = new HashMap<>(baseLayer.effectiveDialData(serial, profile));
        var pressed = new TreeSet<>(profile.getButtonData().keySet());
        pressed.addAll(baseLayer.bankedControls(serial, profile)); // a bank can bring press actions of its own
        baseLayer.baseLayer(serial).ifPresent(base -> pressed.addAll(base.getButtonData().keySet())); // and the base layer
        for (var idx : pressed) {
            var button = baseLayer.effectiveButton(serial, profile, idx);
            if (Commands.hasCommands(button)) {
                merged.merge(idx, button, MuteStates::concat);
            }
        }
        return merged;
    }

    private static Commands concat(Commands dial, Commands button) {
        var all = new ArrayList<Command>(dial.getCommands());
        all.addAll(button.getCommands());
        return new Commands(all, dial.getType());
    }

    /** The first resolver that knows the target answers; a target nobody knows counts as not muted. */
    public boolean muted(@Nullable Commands commands, @Nullable String target) {
        var actions = commands == null ? Commands.EMPTY : commands;
        var normalized = StringUtils.isBlank(target) || LightingConfig.LEGACY_FOLLOW_TARGET.equals(target) ? MuteStateResolver.FOLLOW : target;
        for (var resolver : resolvers) {
            try {
                var result = resolver.resolve(actions, normalized);
                if (result.isPresent()) {
                    return result.get();
                }
            } catch (RuntimeException e) {
                // one misbehaving resolver must not stop the others, nor the thread that asks
                log.warn("Mute resolver {} failed for target '{}'; treating as not muted", resolver.getClass().getSimpleName(), normalized, e);
            }
        }
        return false;
    }
}
