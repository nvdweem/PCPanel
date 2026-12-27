package com.getpcpanel.integration.voicemeeter;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.integration.volume.mutecolor.MuteOverridesDirtyEvent;
import com.getpcpanel.integration.volume.mutecolor.MuteStateResolver;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterAdvanced;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterAdvancedButton;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterBasic;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterBasicButton;
import com.getpcpanel.integration.voicemeeter.Voicemeeter.ButtonType;
import com.getpcpanel.integration.voicemeeter.Voicemeeter.ControlType;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

/**
 * Mute state of a VoiceMeeter strip/bus. VoiceMeeter pushes mute changes as {@link VoiceMeeterMuteEvent};
 * this resolver caches the last-seen state per control and, after updating the cache, fires a
 * {@link MuteOverridesDirtyEvent} so the override colors recompute against fresh state. Supports a
 * control following its own basic/advanced VoiceMeeter command — dial or button, the dial winning when
 * it has both — and the legacy {@code VoiceMeeter: …} named-target pattern.
 */
@ApplicationScoped
public class VoiceMeeterMuteResolver implements MuteStateResolver {
    /** Named-target form: {@code VoiceMeeter: (Input|Output) <idx1-based>, <ButtonType>}. */
    public static final Pattern VM_PATTERN = Pattern.compile("VoiceMeeter: (Input|Output) (\\d+), (.*)");
    private static final Pattern ADVANCED = Pattern.compile("^(Strip|Bus)\\[(\\d+)]", Pattern.CASE_INSENSITIVE);

    @Inject
    Event<MuteOverridesDirtyEvent> dirty;
    @Inject
    Voicemeeter voicemeeter;

    private final Map<VmKey, Boolean> cache = new ConcurrentHashMap<>();

    public void onMute(@Observes VoiceMeeterMuteEvent event) {
        cache.put(new VmKey(event.ct(), event.idx(), event.button()), event.state());
        dirty.fire(new MuteOverridesDirtyEvent());
    }

    @Override
    public Optional<Boolean> resolve(Commands command, String target) {
        if (FOLLOW.equals(target)) {
            var basic = command.getCommand(CommandVoiceMeeterBasic.class).orElse(null);
            if (basic != null) {
                return lookup(basic.getCt(), basic.getIndex(), ButtonType.MUTE);
            }
            var advanced = command.getCommand(CommandVoiceMeeterAdvanced.class).orElse(null);
            if (advanced != null) {
                return fromFullParam(advanced.getFullParam());
            }
            var basicButton = command.getCommand(CommandVoiceMeeterBasicButton.class).orElse(null);
            if (basicButton != null) {
                return lookup(basicButton.getCt(), basicButton.getIndex(), ButtonType.MUTE);
            }
            var advancedButton = command.getCommand(CommandVoiceMeeterAdvancedButton.class).orElse(null);
            if (advancedButton != null) {
                return fromFullParam(advancedButton.getFullParam());
            }
            return Optional.empty();
        }

        var matcher = VM_PATTERN.matcher(target);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        var ct = ControlType.fromDn(matcher.group(1));
        var button = ButtonType.fromName(matcher.group(3));
        if (ct == null || button == null) {
            return Optional.empty();
        }
        return lookup(ct, NumberUtils.toInt(matcher.group(2), 0) - 1, button);
    }

    /** A raw parameter such as {@code Strip[0].Mute} or {@code Bus[1].Gain} → the MUTE state of the
     *  strip/bus it addresses, whichever of its parameters the control itself drives. */
    private Optional<Boolean> fromFullParam(String fullParam) {
        var matcher = ADVANCED.matcher(StringUtils.defaultString(fullParam));
        if (!matcher.find()) {
            return Optional.empty();
        }
        var ct = "bus".equalsIgnoreCase(matcher.group(1)) ? ControlType.BUS : ControlType.STRIP;
        return lookup(ct, NumberUtils.toInt(matcher.group(2), 0), ButtonType.MUTE);
    }

    private Optional<Boolean> lookup(ControlType ct, int idx, ButtonType button) {
        voicemeeter.asked();
        return Optional.ofNullable(cache.get(new VmKey(ct, idx, button)));
    }

    private record VmKey(ControlType ct, int idx, ButtonType button) {
    }
}
