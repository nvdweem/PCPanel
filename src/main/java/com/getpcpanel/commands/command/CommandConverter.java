package com.getpcpanel.commands.command;

import com.getpcpanel.integration.keyboard.command.CommandKeystroke;
import com.getpcpanel.integration.keyboard.command.CommandMedia;
import com.getpcpanel.integration.profile.command.CommandProfile;
import com.getpcpanel.integration.program.command.CommandEndProgram;
import com.getpcpanel.integration.program.command.CommandShortcut;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDeviceToggle;
import com.getpcpanel.integration.volume.command.CommandVolumeDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeDeviceMute;
import com.getpcpanel.integration.volume.command.CommandVolumeFocus;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.command.CommandVolumeProcessMute;
import static com.getpcpanel.commands.command.CommandNoOp.NOOP;

import java.util.List;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

import com.getpcpanel.integration.keyboard.command.CommandMedia.VolumeButton;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.volume.platform.MuteType;
import com.getpcpanel.integration.obs.command.CommandObsMuteSource;
import com.getpcpanel.integration.obs.command.CommandObsSetScene;
import com.getpcpanel.integration.obs.command.CommandObsSetSourceVolume;
import com.getpcpanel.integration.voicemeeter.Voicemeeter.ButtonControlMode;
import com.getpcpanel.integration.voicemeeter.Voicemeeter.ButtonType;
import com.getpcpanel.integration.voicemeeter.Voicemeeter.ControlType;
import com.getpcpanel.integration.voicemeeter.Voicemeeter.DialControlMode;
import com.getpcpanel.integration.voicemeeter.Voicemeeter.DialType;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterAdvanced;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterAdvancedButton;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterBasic;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterBasicButton;

import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

@Log4j2
public final class CommandConverter {
    private CommandConverter() {
    }

    public static Command convert(String[] data) {
        if (data == null || data.length < 1 || StringUtils.isBlank(data[0])) {
            return NOOP;
        }

        return switch (data[0]) {
            // Dials
            case "app_volume" -> {
                var device = data[3];
                var apps = StreamEx.of(data[1], data[2]).map(StringUtils::trimToNull).nonNull().toList();
                yield new CommandVolumeProcess(apps, device, false, DialCommandParams.DEFAULT);
            }
            case "focus_volume" -> new CommandVolumeFocus(DialCommandParams.DEFAULT);
            case "device_volume" -> new CommandVolumeDevice(data[1], false, DialCommandParams.DEFAULT);
            case "obs_dial" -> new CommandObsSetSourceVolume(data[2], DialCommandParams.DEFAULT);
            case "voicemeeter_dial" -> {
                if ("basic".equals(data[1])) {
                    yield new CommandVoiceMeeterBasic(ControlType.valueOf(data[2]), NumberUtils.toInt(data[3], 1), DialType.valueOf(data[4]), DialCommandParams.DEFAULT);
                } else if ("advanced".equals(data[1])) {
                    var dt = DialControlMode.valueOf(data[3]);
                    yield new CommandVoiceMeeterAdvanced(data[2], dt, DialCommandParams.DEFAULT);
                }
                yield NOOP;
            }

            // Buttons
            case "keystroke" -> {
                if (StringUtils.isBlank(data[1]))
                    yield NOOP;
                yield new CommandKeystroke(CommandKeystroke.KeystrokeType.KEY, data[1], null);
            }
            case "shortcut" -> new CommandShortcut(data[1], null, false, false);
            case "media" -> VolumeButton.tryValueOf(data[1]).map(v -> new CommandMedia(v, List.of(), false)).map(Command.class::cast).orElse(NOOP);
            case "end_program" -> new CommandEndProgram(StringUtils.equals("specific", data[1]), data[2], null);
            case "sound_device" -> new CommandVolumeDefaultDevice(data[1]);
            case "toggle_device" -> new CommandVolumeDefaultDeviceToggle(List.of(data[1].split("\\|")));
            case "mute_app" -> new CommandVolumeProcessMute(Set.of(data[1]), MuteType.valueOf(data[2]));
            case "mute_device" -> new CommandVolumeDeviceMute(data[1], MuteType.valueOf(data[2]));
            case "obs_button" -> {
                if ("set_scene".equals(data[1])) {
                    yield new CommandObsSetScene(data[2]);
                } else if ("mute_source".equals(data[1])) {
                    yield new CommandObsMuteSource(data[2], MuteType.valueOf(data[3]));
                }
                yield NOOP;
            }
            case "voicemeeter_button" -> {
                if ("basic".equals(data[1])) {
                    yield new CommandVoiceMeeterBasicButton(ControlType.valueOf(data[2]), NumberUtils.toInt(data[3], 1), ButtonType.valueOf(data[4]));
                } else if ("advanced".equals(data[1])) {
                    var bt = ButtonControlMode.valueOf(data[3]);
                    yield new CommandVoiceMeeterAdvancedButton(data[2], bt, null);
                }
                yield NOOP;
            }
            case "profile" -> {
                if (data[1] == null)
                    yield NOOP;
                yield new CommandProfile(data[1]);
            }

            default -> NOOP;
        };
    }
}
