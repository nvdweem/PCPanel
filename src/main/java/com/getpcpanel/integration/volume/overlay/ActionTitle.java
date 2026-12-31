package com.getpcpanel.integration.volume.overlay;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.ControlName;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.dialvalue.command.CommandSetDialValue;
import com.getpcpanel.integration.clipboard.command.CommandSetClipboard;
import com.getpcpanel.integration.device.command.CommandShowVirtualDevice;
import com.getpcpanel.integration.discord.command.CommandDiscordMute;
import com.getpcpanel.integration.homeassistant.HaActionYaml;
import com.getpcpanel.integration.homeassistant.command.CommandHomeAssistantAction;
import com.getpcpanel.integration.keyboard.command.CommandKeystroke;
import com.getpcpanel.integration.keyboard.command.CommandKeystroke.KeystrokeType;
import com.getpcpanel.integration.keyboard.command.CommandMedia;
import com.getpcpanel.integration.obs.command.CommandObsMuteSource;
import com.getpcpanel.integration.output.command.CommandHttpRequest;
import com.getpcpanel.integration.profile.command.CommandProfile;
import com.getpcpanel.integration.program.command.CommandEndProgram;
import com.getpcpanel.integration.program.command.CommandRun;
import com.getpcpanel.integration.program.command.CommandShortcut;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDeviceToggle;
import com.getpcpanel.integration.volume.command.CommandVolumeDeviceMute;
import com.getpcpanel.integration.volume.command.CommandVolumeFocus;
import com.getpcpanel.integration.volume.command.CommandVolumeFocusMute;
import com.getpcpanel.integration.volume.command.CommandVolumeProcessMute;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.MuteType;
import com.getpcpanel.util.CdiHelper;
import com.getpcpanel.util.LogSafe;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * What an action does in a few words, for someone who looks up what a control is for: "Mute Spotify", "Play / pause".
 * It is on the screen for anyone to read, so it never holds what can be a password or key: typed or copied text, and the
 * rest of a command line or web address.
 */
@Log4j2
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ActionTitle {
    /** The actions of one slot, in order; blank without any. */
    public static String of(@Nullable Commands commands, String serial, int control) {
        if (!Commands.hasCommands(commands)) {
            return "";
        }
        var between = commands.getType() == CommandsType.sequential ? " → " : " + ";
        return StreamEx.of(commands.getCommands()).map(c -> of(c, serial, control)).filter(StringUtils::isNotBlank).distinct().joining(between);
    }

    static String of(Command command, String serial, int control) {
        try {
            return StringUtils.defaultIfBlank(StringUtils.normalizeSpace(title(command, serial, control)), ControlName.typeOf(command));
        } catch (RuntimeException e) {
            log.debug("No title for {}", command.getClass().getSimpleName(), e);
            return ControlName.typeOf(command);
        }
    }

    @Nullable
    private static String title(Command command, String serial, int control) {
        return switch (command) {
            case CommandVolumeFocus ignored -> "Focused app";
            case CommandVolumeProcessMute c -> mute(c.getMuteType(), StreamEx.of(c.getProcessName()).map(AppRef::shortLabel).joining(", "));
            case CommandVolumeFocusMute c -> mute(c.getMuteType(), "focused app");
            case CommandVolumeDeviceMute c -> mute(c.getMuteType(), device(c.getDeviceId()));
            case CommandVolumeDefaultDevice c -> c.getOverlayText();
            case CommandVolumeDefaultDeviceToggle ignored -> "Next default device";
            case CommandMedia c -> media(c);
            case CommandKeystroke c -> c.getType() == KeystrokeType.TEXT ? "Type text" : c.getKeystroke();
            case CommandRun c -> "Run " + LogSafe.program(c.getCommand());
            case CommandShortcut c -> "Open " + (StringUtils.contains(c.getShortcut(), "://") ? host(c.getShortcut()) : fileName(c.buildLabel()));
            case CommandEndProgram c -> "Close " + (c.isSpecific() ? StreamEx.of(c.getApps()).map(AppRef::shortLabel).joining(", ") : "focused app");
            case CommandProfile c -> StringUtils.isBlank(c.getProfile()) ? "" : "Profile " + c.getProfile();
            case CommandHomeAssistantAction c -> homeAssistant(c.getAction());
            case CommandShowVirtualDevice ignored -> "Show virtual device";
            case CommandSetDialValue c -> of(c.getCommands(), serial, control) + " " + c.getValue() + "%";
            case CommandDiscordMute c -> mute(c.getMuteType(), StringUtils.isBlank(c.getTarget()) || CommandDiscordMute.SELF.equals(c.getTarget()) ? "yourself" : c.getTarget());
            case CommandObsMuteSource c -> mute(c.getSource());
            // their labels show what they send
            case CommandSetClipboard ignored -> "";
            case CommandHttpRequest ignored -> "";
            default -> StringUtils.replaceOnce(ControlName.of(command, serial, control), "(Un)Mute ", "Mute ");
        };
    }

    private static String mute(@Nullable String what) {
        return mute(null, StringUtils.defaultString(what));
    }

    private static String mute(@Nullable MuteType type, String what) {
        return (type == MuteType.unmute ? "Unmute " : "Mute ") + what;
    }

    private static String device(@Nullable String id) {
        var snd = CdiHelper.getBean(ISndCtrl.class);
        AudioDevice device = snd.getDevice(snd.defaultDeviceOnEmpty(id));
        return device == null ? "device" : StringUtils.substringBefore(device.name(), " (");
    }

    private static String media(CommandMedia command) {
        var key = switch (command.getButton()) {
            case playPause -> "Play / pause";
            case next -> "Next track";
            case prev -> "Previous track";
            case stop -> "Stop";
            case mute -> "Mute";
        };
        return command.getApps().isEmpty() ? key : key + " " + AppRef.shortLabel(command.getApps().getFirst());
    }

    private static String host(String url) {
        return StringUtils.substringAfter(LogSafe.origin(url), "://");
    }

    private static String fileName(String path) {
        return StringUtils.substringAfterLast("/" + path.replace('\\', '/'), "/");
    }

    private static String homeAssistant(@Nullable String yaml) {
        var target = HaActionYaml.target(yaml);
        return target.entity() == null ? target.action() : HaActionYaml.readable(target.entity());
    }
}
