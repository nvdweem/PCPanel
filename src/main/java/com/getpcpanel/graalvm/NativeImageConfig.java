package com.getpcpanel.graalvm;

import org.hid4java.jna.DarwinHidApiLibrary;
import org.hid4java.jna.HidApi;
import org.hid4java.jna.HidApiLibrary;
import org.hid4java.jna.HidDeviceInfoStructure;
import org.hid4java.jna.HidDeviceStructure;
import org.hid4java.jna.HidrawHidApiLibrary;
import org.hid4java.jna.LibusbHidApiLibrary;
import org.hid4java.jna.WideStringBuffer;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.DeviceSet;
import com.getpcpanel.integration.analogbands.command.AnalogBand;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.analogbands.command.CommandAnalogBands;
import com.getpcpanel.integration.analogbands.command.CommandChangeActions;
import com.getpcpanel.integration.analogbands.command.CommandStepActions;
import com.getpcpanel.integration.device.command.CommandBrightness;
import com.getpcpanel.integration.device.command.CommandShowControls;
import com.getpcpanel.integration.device.command.CommandShowVirtualDevice;
import com.getpcpanel.integration.dialvalue.command.CommandSetDialValue;
import com.getpcpanel.integration.program.command.CommandEndProgram;
import com.getpcpanel.integration.output.command.CommandHttpRequest;
import com.getpcpanel.integration.clipboard.command.CommandSetClipboard;
import com.getpcpanel.integration.display.command.CommandDisplayBrightness;
import com.getpcpanel.integration.display.command.CommandDisplaysOff;
import com.getpcpanel.integration.display.rest.dto.DisplayDto;
import com.getpcpanel.integration.webui.command.CommandOpenWebUi;
import com.getpcpanel.integration.keyboard.command.CommandKeystroke;
import com.getpcpanel.integration.keyboard.command.CommandMedia;
import com.getpcpanel.integration.keyboard.command.CommandMedia.VolumeButton;
import com.getpcpanel.integration.mqtt.MqttDeviceService;
import com.getpcpanel.integration.mqtt.MqttHomeAssistantHelper;
import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.volume.platform.osx.CoreAudioLib;
import com.getpcpanel.integration.volume.platform.osx.CoreAudioTapLib;
import com.getpcpanel.integration.discord.rest.dto.DiscordStatusDto;
import com.getpcpanel.integration.voicemeeter.rest.VoiceMeeterResource;
import com.getpcpanel.integration.mqtt.command.CommandMqttPublish;
import com.getpcpanel.commands.command.CommandNoOp;
import com.getpcpanel.commands.command.CommandUnknown;
import com.getpcpanel.integration.obs.command.CommandObs;
import com.getpcpanel.integration.obs.command.CommandObsAction;
import com.getpcpanel.integration.obs.command.CommandObsAction.ObsActionType;
import com.getpcpanel.integration.obs.command.CommandObsMuteSource;
import com.getpcpanel.integration.obs.command.CommandObsSetScene;
import com.getpcpanel.integration.obs.command.CommandObsSetSourceVolume;
import com.getpcpanel.integration.osc.command.CommandOscSend;
import com.getpcpanel.integration.profile.command.CommandProfile;
import com.getpcpanel.integration.profile.command.CommandSelectBank;
import com.getpcpanel.integration.program.command.CommandRun;
import com.getpcpanel.integration.program.command.CommandShortcut;
import com.getpcpanel.commands.command.CommandValueOutput;
import com.getpcpanel.shortcuts.GlobalShortcut;
import com.getpcpanel.shortcuts.ShortcutStatus;
import com.getpcpanel.shortcuts.dto.ShortcutRecordingDto;
import com.getpcpanel.shortcuts.dto.ShortcutStateDto;
import com.getpcpanel.shortcuts.dto.ShortcutsDto;
import com.getpcpanel.shortcuts.dto.VirtualDeviceShortcutDto;
import com.getpcpanel.shortcuts.dto.VirtualDeviceShortcutUpdateDto;
import com.getpcpanel.sleepdetection.MacPowerLib;
import com.getpcpanel.util.version.Version;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeter;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterAdvanced;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterAdvancedButton;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterBasic;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeterBasicButton;
import com.getpcpanel.integration.volume.command.CommandVolume;
import com.getpcpanel.integration.volume.command.CommandVolumeApplicationDeviceToggle;
import com.getpcpanel.integration.volume.command.ChooseAppMode;
import com.getpcpanel.integration.volume.command.CommandVolumeFocusToDial;
import com.getpcpanel.integration.volume.command.FocusAppMode;
import com.getpcpanel.integration.volume.command.CommandVolumeAppOutput;
import com.getpcpanel.integration.volume.command.CommandVolumeChooseApp;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDeviceAdvanced;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDeviceToggle;
import com.getpcpanel.integration.volume.command.CommandVolumeDefaultDeviceToggleAdvanced;
import com.getpcpanel.integration.volume.command.CommandVolumeDevice;
import com.getpcpanel.integration.volume.command.CommandVolumeDeviceMute;
import com.getpcpanel.integration.volume.command.CommandVolumeFocus;
import com.getpcpanel.integration.volume.command.CommandVolumeFocusMute;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.command.CommandVolumeProcessMute;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.integration.discord.command.CommandDiscord;
import com.getpcpanel.integration.discord.command.CommandDiscordJoinVoice;
import com.getpcpanel.integration.discord.command.CommandDiscordLeaveVoice;
import com.getpcpanel.integration.discord.command.CommandDiscordMute;
import com.getpcpanel.integration.discord.command.CommandDiscordScreenShare;
import com.getpcpanel.integration.discord.command.CommandDiscordToggleVideo;
import com.getpcpanel.integration.discord.command.CommandDiscordSelectUser;
import com.getpcpanel.integration.discord.command.CommandDiscordSelectedUserMute;
import com.getpcpanel.integration.discord.command.CommandDiscordSelectedUserVolume;
import com.getpcpanel.integration.discord.command.CommandDiscordVolume;
import com.getpcpanel.integration.discord.command.CommandDiscordSelfDeafen;
import com.getpcpanel.integration.discord.command.CommandDiscordSelfInputVolume;
import com.getpcpanel.integration.discord.command.CommandDiscordSelfMute;
import com.getpcpanel.integration.discord.command.CommandDiscordSelfOutputVolume;
import com.getpcpanel.integration.discord.command.CommandDiscordUserMute;
import com.getpcpanel.integration.discord.command.CommandDiscordUserVolume;
import com.getpcpanel.integration.homeassistant.command.CommandHomeAssistant;
import com.getpcpanel.integration.homeassistant.command.CommandHomeAssistantAction;
import com.getpcpanel.integration.homeassistant.command.CommandHomeAssistantValue;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServer;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantEntityDto;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServerStatus;
import com.getpcpanel.device.feedback.ControlFace;
import com.getpcpanel.device.feedback.ShownText;
import com.getpcpanel.device.descriptor.AnalogInputSpec;
import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.device.descriptor.AnalogOutputSpec;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.device.descriptor.DigitalInputSpec;
import com.getpcpanel.device.descriptor.DiscoveryMode;
import com.getpcpanel.device.descriptor.GlobalLightingSpec;
import com.getpcpanel.device.descriptor.LightColorModel;
import com.getpcpanel.device.descriptor.LightGroupKind;
import com.getpcpanel.device.descriptor.LightOutputSpec;
import com.getpcpanel.device.provider.midi.platform.linux.AlsaSeq;
import com.getpcpanel.device.provider.midi.platform.osx.CoreMidi;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.Save;
import com.getpcpanel.integration.discord.dto.DiscordAuth;
import com.getpcpanel.integration.discord.dto.DiscordSeenUser;
import com.getpcpanel.integration.discord.dto.DiscordSettings;
import com.getpcpanel.integration.volume.FocusVolumeOverride;
import com.getpcpanel.integration.volume.FocusVolumeTarget;
import com.getpcpanel.profile.dto.CurveDefinition;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationShow;
import com.getpcpanel.alerts.AlertResource;
import com.getpcpanel.agent.AgentRequests;
import com.getpcpanel.agent.dto.AgentAppDto;
import com.getpcpanel.agent.dto.AgentStateDto;
import com.getpcpanel.agent.rest.AgentResource;
import com.getpcpanel.rest.model.ws.WsAgentRequestsEvent;
import com.getpcpanel.rest.model.ws.WsSettingsChangedEvent;
import com.getpcpanel.rest.model.ws.WsAlertsLitEvent;
import com.getpcpanel.rest.model.ws.WsDeviceOrderEvent;
import com.getpcpanel.rest.model.ws.WsIntegrationStatusEvent;
import com.getpcpanel.profile.setup.dto.CopiedLook;
import com.getpcpanel.profile.setup.dto.CopyActionsRequest;
import com.getpcpanel.profile.setup.dto.SetupExport;
import com.getpcpanel.rest.model.dto.LearnedSourceDto;
import com.getpcpanel.profile.setup.dto.SetupExportRequest;
import com.getpcpanel.profile.setup.dto.SetupPreview;
import com.getpcpanel.profile.setup.dto.ShareLinkDto;
import com.getpcpanel.profile.setup.dto.ShareRequest;
import com.getpcpanel.profile.setup.dto.StarterSetupDto;
import com.getpcpanel.rest.model.ws.WsBanksChangedEvent;
import com.getpcpanel.rest.model.ws.WsDeviceRemovedEvent;
import com.getpcpanel.rest.model.ws.WsBrightnessOwnerEvent;
import com.getpcpanel.rest.model.ws.WsOutputChangedEvent;
import com.getpcpanel.rest.model.ws.WsBankChangedEvent;
import com.getpcpanel.rest.model.ws.WsOutputFollowingEvent;
import com.getpcpanel.rest.model.ws.WsControlPositionEvent;
import com.getpcpanel.rest.model.ws.WsVirtualFunctionEvent;
import com.getpcpanel.rest.model.ws.WsOutputLevelsEvent;
import com.getpcpanel.integration.device.dto.BrightnessOwner;
import com.getpcpanel.integration.device.dto.BrightnessSource;
import com.getpcpanel.profile.dto.SaveBackup;
import com.getpcpanel.rest.model.dto.HistoryDto;
import com.getpcpanel.profile.dto.CurveMode;
import com.getpcpanel.profile.dto.CurvePoint;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.integration.mqtt.dto.MqttSettings;
import com.getpcpanel.integration.mqtt.dto.MqttSettings.HomeAssistantSettings;
import com.getpcpanel.integration.osc.dto.OSCBinding;
import com.getpcpanel.integration.osc.dto.OSCConnectionInfo;
import com.getpcpanel.integration.volume.overlay.OverlayPosition;
import com.getpcpanel.integration.volume.overlay.OverlayTheme;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig.SINGLE_KNOB_MODE;
import com.getpcpanel.profile.dto.SensorLightConfig;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig.SINGLE_LOGO_MODE;
import com.getpcpanel.profile.dto.VisualizerConfig;
import com.getpcpanel.profile.dto.VisualizerSource;
import com.getpcpanel.integration.visualizer.rest.VisualizerResource;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig.SINGLE_SLIDER_LABEL_MODE;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig.SINGLE_SLIDER_MODE;
import com.getpcpanel.integration.sonar.dto.SonarSettings;
import com.getpcpanel.integration.wavelink.dto.WaveLinkSettings;
import com.getpcpanel.integration.volume.OverlayResource;
import com.getpcpanel.rest.PlatformResource;
import com.getpcpanel.rest.model.dto.AddDeejDeviceDto;
import com.getpcpanel.rest.model.dto.AddMapleDeviceDto;
import com.getpcpanel.rest.model.dto.AutostartRequestDto;
import com.getpcpanel.rest.model.dto.AutostartStateDto;
import com.getpcpanel.rest.model.dto.LightingTraceRequestDto;
import com.getpcpanel.rest.model.dto.LightingTraceStateDto;
import com.getpcpanel.rest.model.dto.GnomeFocusDto;
import com.getpcpanel.rest.model.dto.GnomeFocusRequestDto;
import com.getpcpanel.rest.model.dto.PanelAccessDto;
import com.getpcpanel.rest.model.dto.PanelAllowDto;
import com.getpcpanel.rest.model.dto.PlatformLimitsDto;
import com.getpcpanel.rest.model.dto.DeviceDto;
import com.getpcpanel.rest.model.dto.MidiDeviceDto;
import com.getpcpanel.rest.model.dto.MidiDeviceStatusDto;
import com.getpcpanel.rest.model.dto.MidiTemplateInfoDto;
import com.getpcpanel.rest.model.dto.StepNowDto;
import com.getpcpanel.rest.model.dto.AddVirtualDeviceDto;
import com.getpcpanel.rest.model.dto.SetMidiTemplateDto;
import com.getpcpanel.rest.model.dto.VirtualDeviceDto;
import com.getpcpanel.rest.model.dto.VirtualFunctionDto;
import com.getpcpanel.rest.model.dto.VirtualInputDto;
import com.getpcpanel.rest.model.dto.OnboardingDto;
import com.getpcpanel.rest.model.dto.OutputDefaultDto;
import com.getpcpanel.rest.model.dto.InstalledAppDto;
import com.getpcpanel.rest.model.dto.ProcessDto;
import com.getpcpanel.rest.model.dto.ProfileDto;
import com.getpcpanel.rest.model.dto.ProfileSettingsDto;
import com.getpcpanel.rest.model.dto.SerialPortDto;
import com.getpcpanel.integration.wavelink.command.CommandWaveLink;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkAddFocusToChannel;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkChange;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkChangeLevel;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkChangeMute;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkChannelEffect;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkMainOutput;
import com.getpcpanel.integration.wavelink.command.WaveLinkCommandTarget;
import com.getpcpanel.integration.sonar.command.CommandSonar;
import com.getpcpanel.integration.sonar.command.CommandSonarMute;
import com.getpcpanel.integration.sonar.command.CommandSonarVolume;
import com.getpcpanel.integration.sonar.rest.dto.SonarStatusDto;
import com.getpcpanel.integration.streamdeck.command.CommandStreamDeckAction;
import com.getpcpanel.integration.streamdeck.rest.dto.StreamDeckDto;

import dev.niels.wavelink.impl.model.WaveLinkApp;
import dev.niels.wavelink.impl.model.WaveLinkChannel;
import dev.niels.wavelink.impl.model.WaveLinkEffect;
import dev.niels.wavelink.impl.model.WaveLinkGain;
import dev.niels.wavelink.impl.model.WaveLinkImage;
import dev.niels.wavelink.impl.model.WaveLinkInput;
import dev.niels.wavelink.impl.model.WaveLinkInputDevice;
import dev.niels.wavelink.impl.model.WaveLinkMainOutput;
import dev.niels.wavelink.impl.model.WaveLinkMix;
import dev.niels.wavelink.impl.model.WaveLinkOutput;
import dev.niels.wavelink.impl.model.WaveLinkOutputDevice;
import dev.niels.wavelink.impl.rpc.JsonRpcMessage;
import dev.niels.wavelink.impl.rpc.JsonRpcResponse;
import dev.niels.wavelink.impl.rpc.JsonRpcResponse.ErrorDetail;
import dev.niels.wavelink.impl.rpc.WaveLinkAddToChannelCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkChannelChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkChannelsChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkFocusedAppChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkGetApplicationInfo;
import dev.niels.wavelink.impl.rpc.WaveLinkGetChannels;
import dev.niels.wavelink.impl.rpc.WaveLinkGetInputDevices;
import dev.niels.wavelink.impl.rpc.WaveLinkGetMixes;
import dev.niels.wavelink.impl.rpc.WaveLinkGetOutputDevices;
import dev.niels.wavelink.impl.rpc.WaveLinkInputDeviceChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkJsonRpcCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkMixChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkOutputDeviceChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkSetChannelCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkSetInputDeviceCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkSetMixCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkSetOutputDeviceCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkSetSubscription;
import dev.niels.wavelink.impl.rpc.WaveLinkUnknownCommand;
import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * GraalVM native image reflection hints.
 *
 * <p>Jackson deserializes {@link Command} subtypes via {@code @JsonTypeInfo(use = ID.CLASS)}, so
 * every concrete subtype must be registered for reflection.  All profile/command model classes that
 * are serialized/deserialized by Jackson are collected here.
 *
 * <p>hid4java JNA structures and library interfaces are also registered here for JNA reflective
 * instantiation and field access.
 */
@RegisterForReflection(targets = {
        // hid4java JNA library + structure classes (JNA needs reflection to instantiate structures)
        HidApi.class,
        HidApiLibrary.class,
        // hid4java 0.8 loads hidapi on macOS through this platform-specific Library (Native.load creates
        // a JNA proxy — also registered in proxy-config.json). Without it HID scanning fails in the
        // native image on macOS.
        DarwinHidApiLibrary.class,
        HidDeviceInfoStructure.class,
        HidDeviceStructure.class,
        HidrawHidApiLibrary.class,
        LibusbHidApiLibrary.class,
        WideStringBuffer.class,

        // MQTT button-click event + Home Assistant discovery payloads (Jackson-serialized). Public so
        // they are referenced here by .class — compiler-checked — instead of fragile String class names.
        MqttDeviceService.MqttEvent.class,
        MqttHomeAssistantHelper.HomeAssistantAvailability.class,
        MqttHomeAssistantHelper.HomeAssistantButtonConfig.class,
        MqttHomeAssistantHelper.HomeAssistantButtonEventConfig.class,
        MqttHomeAssistantHelper.HomeAssistantDevice.class,
        MqttHomeAssistantHelper.HomeAssistantLightConfig.class,
        MqttHomeAssistantHelper.HomeAssistantNumberConfig.class,

        // GitHub release version model – deserialized by a plain ObjectMapper in VersionChecker
        // (records need their canonical creator registered).
        Version.class,
        Version.SemVer.class,

        // Project CoreAudio JNA binding: the property-address Structure (instantiated per call), the
        // change-listener Callback (used for default-device/volume notifications) and the process-tap
        // render Callback (invoked by CoreAudio's IO thread for per-app volume).
        CoreAudioLib.AudioObjectPropertyAddress.class,
        CoreAudioLib.AudioObjectPropertyListenerProc.class,
        CoreAudioTapLib.AudioDeviceIOProc.class,
        // macOS IOKit power-notification callback (sleep/wake).
        MacPowerLib.IOKit.PowerCallback.class,
        // MIDI transports: the ALSA sequencer and libc poll (Linux), CoreMIDI and its read proc (macOS).
        AlsaSeq.class,
        AlsaSeq.LibC.class,
        CoreMidi.class,
        CoreMidi.MIDIReadProc.class,
        CoreMidi.RunLoop.class,


        // Command type hierarchy
        Command.class,
        CommandAnalogBands.class,
        CommandStepActions.class,
        CommandChangeActions.class,
        CommandBrightness.class,
        CommandSetDialValue.class,
        CommandEndProgram.class,
        CommandKeystroke.class,
        CommandMedia.class,
        VolumeButton.class,
        CommandSetClipboard.class,
        CommandDisplayBrightness.class,
        CommandDisplaysOff.class,
        CommandOpenWebUi.class,
        CommandNoOp.class,
        CommandUnknown.class,
        CommandObs.class,
        CommandObsAction.class,
        ObsActionType.class,
        CommandObsMuteSource.class,
        CommandObsSetScene.class,
        CommandObsSetSourceVolume.class,
        CommandProfile.class,
        CommandSelectBank.class,
        CommandShowControls.class,
        CommandShowVirtualDevice.class,
        CommandShowVirtualDevice.Place.class,
        CommandRun.class,
        CommandShortcut.class,

        // Generic output commands (HTTP / MQTT / OSC) — also extend Command → ID.CLASS polymorphism
        CommandValueOutput.class,
        CommandHttpRequest.class,
        CommandMqttPublish.class,
        CommandOscSend.class,
        CommandVoiceMeeter.class,
        CommandVoiceMeeterAdvanced.class,
        CommandVoiceMeeterAdvancedButton.class,
        CommandVoiceMeeterBasic.class,
        CommandVoiceMeeterBasicButton.class,
        CommandVolume.class,
        CommandVolumeApplicationDeviceToggle.class,
        CommandVolumeAppOutput.class,
        CommandVolumeChooseApp.class,
        ChooseAppMode.class,
        CommandVolumeFocusToDial.class,
        FocusAppMode.class,
        CommandVolumeDefaultDevice.class,
        CommandVolumeDefaultDeviceAdvanced.class,
        CommandVolumeDefaultDeviceToggle.class,
        CommandVolumeDefaultDeviceToggleAdvanced.class,
        CommandVolumeDevice.class,
        CommandVolumeDeviceMute.class,
        CommandVolumeFocus.class,
        CommandVolumeFocusMute.class,
        CommandVolumeProcess.class,
        CommandVolumeProcessMute.class,

        // Home Assistant command hierarchy (also extends Command → ID.CLASS polymorphism)
        CommandHomeAssistant.class,
        CommandHomeAssistantValue.class,
        CommandHomeAssistantAction.class,

        // WaveLink command hierarchy (also extends Command → ID.CLASS polymorphism)
        CommandWaveLink.class,
        CommandWaveLinkAddFocusToChannel.class,
        CommandWaveLinkChange.class,
        CommandWaveLinkChangeLevel.class,
        CommandWaveLinkChangeMute.class,
        CommandWaveLinkChannelEffect.class,
        CommandWaveLinkMainOutput.class,
        WaveLinkCommandTarget.class,

        // Sonar command hierarchy (also extends Command → ID.CLASS polymorphism). SonarChannel/SonarMixSelection
        // are enums, which serialize by name and need no registration of their own.
        CommandSonar.class,
        CommandSonarVolume.class,
        CommandSonarMute.class,

        CommandStreamDeckAction.class,

        // Discord command hierarchy (also extends Command → ID.CLASS polymorphism)
        CommandDiscord.class,
        CommandDiscordMute.class,
        CommandDiscordVolume.class,
        CommandDiscordSelectUser.class,
        CommandDiscordSelectedUserVolume.class,
        CommandDiscordSelectedUserMute.class,
        CommandDiscordScreenShare.class,
        CommandDiscordToggleVideo.class,
        CommandDiscordSelfMute.class,
        CommandDiscordSelfDeafen.class,
        CommandDiscordUserMute.class,
        CommandDiscordSelfInputVolume.class,
        CommandDiscordSelfOutputVolume.class,
        CommandDiscordUserVolume.class,
        CommandDiscordJoinVoice.class,
        CommandDiscordLeaveVoice.class,

        // WaveLink RPC protocol classes (Jackson @JsonSubTypes / @JsonTypeInfo)
        JsonRpcMessage.class,
        JsonRpcResponse.class,
        ErrorDetail.class,
        WaveLinkJsonRpcCommand.class,
        WaveLinkChannelChangedCommand.class,
        WaveLinkChannelsChangedCommand.class,
        WaveLinkFocusedAppChangedCommand.class,
        WaveLinkMixChangedCommand.class,
        WaveLinkOutputDeviceChangedCommand.class,
        WaveLinkInputDeviceChangedCommand.class,
        WaveLinkGetApplicationInfo.class,
        WaveLinkGetChannels.class,
        WaveLinkGetInputDevices.class,
        WaveLinkGetMixes.class,
        WaveLinkGetOutputDevices.class,
        WaveLinkSetChannelCommand.class,
        WaveLinkSetMixCommand.class,
        WaveLinkSetOutputDeviceCommand.class,
        WaveLinkSetInputDeviceCommand.class,
        WaveLinkSetSubscription.class,
        WaveLinkAddToChannelCommand.class,
        WaveLinkUnknownCommand.class,

        // WaveLink model classes (deserialized from WaveLink JSON API)
        WaveLinkApp.class,
        WaveLinkChannel.class,
        WaveLinkEffect.class,
        WaveLinkGain.class,
        WaveLinkImage.class,
        WaveLinkInput.class,
        WaveLinkInputDevice.class,
        WaveLinkMainOutput.class,
        WaveLinkMix.class,
        WaveLinkOutput.class,
        WaveLinkOutputDevice.class,

        // Device capability descriptor (serialized in DeviceDto / DeviceSnapshotDto, sent to the UI)
        DeviceDescriptor.class,
        AnalogInputSpec.class,
        DigitalInputSpec.class,
        LightOutputSpec.class,
        AnalogOutputSpec.class,
        GlobalLightingSpec.class,
        AnalogKind.class,
        LightColorModel.class,
        LightGroupKind.class,
        DiscoveryMode.class,
        // Array forms of the descriptor's List<record> elements: Jackson serializing a List<record>
        // over REST/WS in the native image needs the element's array type reachable too, and these
        // records were not present when reachability-metadata.json was last traced.
        AnalogInputSpec[].class,
        DigitalInputSpec[].class,
        LightOutputSpec[].class,
        AnalogOutputSpec[].class,
        DeviceLayout.class,
        DeviceLayout.Item.class,
        DeviceLayout.Item[].class,
        DeviceLayout.DisplayColors.class,
        DeviceLayout.Decoration.class,
        DeviceLayout.Decoration[].class,
        DeviceLayout.Function.class,
        DeviceLayout.Function[].class,

        // Serial (Deej, PCPanel Maple) REST DTOs serialized by Jackson
        SerialPortDto.class,
        AddDeejDeviceDto.class,
        AddMapleDeviceDto.class,

        // MIDI REST DTOs serialized by Jackson
        MidiDeviceDto.class,
        MidiDeviceDto[].class,
        MidiDeviceStatusDto.class,
        MidiTemplateInfoDto.class,
        MidiTemplateInfoDto[].class,
        StepNowDto.class,
        SetMidiTemplateDto.class,
        AddVirtualDeviceDto.class,
        VirtualDeviceDto.class,
        VirtualFunctionDto.class,
        VirtualInputDto.class,
        VirtualInputDto.Gesture.class,
        // MIDI templates: read and written by their own ObjectMapper (MidiTemplate.read/write)
        MidiTemplate.class,
        MidiTemplate.MatchRule.class,
        MidiTemplate.Layout.class,
        MidiTemplate.Decoration.class,
        MidiTemplate.Decoration[].class,
        MidiTemplate.DecorationKind.class,
        MidiTemplate.Rect.class,
        MidiTemplate.TemplateControl.class,
        MidiTemplate.TemplateControl[].class,
        MidiTemplate.InputBinding.class,
        MidiTemplate.OutputBinding.class,
        MidiTemplate.OutputBinding[].class,
        MidiTemplate.ControlKind.class,
        MidiTemplate.InputType.class,
        MidiTemplate.RelativeEncoding.class,
        MidiTemplate.OutputRecipe.class,

        // Onboarding hint REST DTO (GET /api/system/onboarding), serialized by Jackson
        OnboardingDto.class,

        // Home Assistant: server config persisted in the save file + REST DTOs (List<record> needs the
        // element AND its array type reachable for Jackson serialization in the native image).
        HomeAssistantServer.class,
        HomeAssistantServer[].class,
        HomeAssistantEntityDto.class,
        HomeAssistantEntityDto[].class,
        HomeAssistantServerStatus.class,
        HomeAssistantServerStatus[].class,

        // Command support types serialized by Jackson
        Commands.class,
        CommandsType.class,
        DeviceSet.class,
        DeviceSet[].class, // CommandVolumeApplicationDeviceToggle.devices is a List<DeviceSet>
        DialCommandParams.class,
        // CommandAnalogBands.bands is a List<AnalogBand>; Jackson needs the record and its array form
        AnalogBand.class,
        AnalogBand[].class,

        // Profile / save model classes (Jackson deserialization of user save file)
        Save.class,
        DeviceSave.class,
        Profile.class,
        LightingConfig.class,
        LightingMode.class,
        SingleKnobLightingConfig.class,
        SINGLE_KNOB_MODE.class,
        SingleSliderLightingConfig.class,
        SINGLE_SLIDER_MODE.class,
        SingleSliderLabelLightingConfig.class,
        SINGLE_SLIDER_LABEL_MODE.class,
        SingleLogoLightingConfig.class,
        SensorLightConfig.class,
        SINGLE_LOGO_MODE.class,
        VisualizerConfig.class,
        VisualizerConfig.VisualizerWhen.class,
        VisualizerConfig.VisualizerStyle.class,
        VisualizerSource.class,
        VisualizerSource[].class,
        VisualizerSource.SourceKind.class,
        VisualizerResource.VisualizerStatusDto.class,
        KnobSetting.class,
        OutputSetting.class,
        OutputDefaultDto.class,
        OutputDefaultDto[].class,
        Bank.class,
        Bank[].class,
        ControlBanks.class,
        MqttSettings.class,
        HomeAssistantSettings.class,
        WaveLinkSettings.class,
        SonarSettings.class,
        // Discord config + machine-managed auth/roster persisted in the save file (List<record> needs the
        // element AND its array type reachable for Jackson in the native image).
        DiscordSettings.class,
        DiscordAuth.class,
        DiscordSeenUser.class,
        DiscordSeenUser[].class,
        OSCConnectionInfo.class,
        OSCBinding.class,
        OverlayPosition.class,
        OverlayTheme.class,

        // Focus-volume override rules persisted in the save file + sent in SettingsDto. Each is a List on
        // its container (Save.focusVolumeOverrides, FocusVolumeOverride.targets), so Jackson needs the
        // element record AND its array form reachable for native serialization.
        FocusVolumeOverride.class,
        FocusVolumeOverride[].class,
        FocusVolumeTarget.class,
        FocusVolumeTarget[].class,

        // Global shortcuts: persisted in the save file + sent in SettingsDto, and how they stand with the system (REST).
        GlobalShortcut.class,
        GlobalShortcut[].class,
        ShortcutStatus.class,
        ShortcutsDto.class,
        VirtualDeviceShortcutDto.class,
        VirtualDeviceShortcutUpdateDto.class,
        ShortcutStateDto.class,
        ShortcutStateDto[].class,
        ShortcutRecordingDto.class,

        // The response-curve library, persisted in the save file + sent in SettingsDto. Same List-of-record
        // shape as the focus-volume rules above (Save.curves, CurveDefinition.points), so the element and
        // its array form both have to be reachable. These hang off Save rather than the Command graph, so
        // ReflectionRegistrationCoverageTest does not reach them — they are registered by hand.
        CurveDefinition.class,
        CurveDefinition[].class,
        NotificationAlert.class,
        NotificationAlert[].class,
        NotificationAlert.AlertTrigger.class,
        NotificationAlert.AlertEffect.class,
        NotificationShow.class,
        AlertResource.ControlNotificationsDto.class,
        com.getpcpanel.device.rest.DeviceResource.BankRenameDto.class,
        com.getpcpanel.device.rest.DeviceResource.ActiveBankDto.class,
        // Pushed over the WebSocket as "alerts_lit"; not reached by the REST or Command walks.
        WsAlertsLitEvent.class,
        WsDeviceOrderEvent.class,
        WsIntegrationStatusEvent.class,
        WsAgentRequestsEvent.class,
        WsSettingsChangedEvent.class,
        AgentStateDto.class,
        AgentStateDto.AgentDto.class,
        AgentStateDto.AgentDto[].class,
        AgentAppDto.class,
        AgentAppDto[].class,
        AgentResource.Result.class,
        AgentResource.Switch.class,
        AgentResource.Permissions.class,
        AgentRequests.Answer.class,
        // Pushed over the WebSocket as "brightness_owner" and inside the device snapshot.
        WsBrightnessOwnerEvent.class,
        WsBanksChangedEvent.class,
        WsDeviceRemovedEvent.class,
        CopiedLook.class,
        CopyActionsRequest.class,
        SetupExport.class,
        ShareLinkDto.class,
        LearnedSourceDto.class,
        LearnedSourceDto[].class,
        ShareRequest.class,
        SetupPreview.class,
        SetupExportRequest.class,
        StarterSetupDto.class,
        StarterSetupDto[].class,
        WsOutputChangedEvent.class,
        WsControlPositionEvent.class,
        WsVirtualFunctionEvent.class,
        WsOutputLevelsEvent.class,
        ShownText.class,
        ControlFace.class,
        WsOutputFollowingEvent.class,
        WsBankChangedEvent.class,
        BrightnessOwner.class,
        BrightnessSource.class,
        CurvePoint.class,
        CurvePoint[].class,
        CurveMode.class,

        // Types a JAX-RS resource method returns. Quarkus registers REST signature types itself, so
        // several of these are redundant today — they are declared anyway, because relying on that
        // leaves the project's correctness resting on framework behavior nothing here asserts, and it
        // has already proven insufficient for array forms (see WaveLinkResponseDto). Declaring them is
        // free at runtime (GraalVM unions the registrations) and makes the requirement explicit and
        // checkable: ReflectionRegistrationCoverageTest walks every resource method return type and
        // fails the build on anything absent here, so a new REST DTO cannot ship unregistered.
        // A List<Foo> needs BOTH Foo and Foo[] — Jackson instantiates the array reflectively per
        // collection, which only happens once the list is non-empty.
        AudioDevice[].class,
        AudioSession[].class,
        ISndCtrl.RunningApplication[].class,
        DeviceDto[].class,
        MidiDeviceDto[].class,
        ProcessDto[].class,
        InstalledAppDto.class, InstalledAppDto[].class,
        ProfileDto[].class,
        ProfileSettingsDto.class,
        SerialPortDto[].class,
        OSCConnectionInfo[].class,
        DiscordStatusDto.class,
        SonarStatusDto.class,
        SonarStatusDto.SonarChannelDto.class, SonarStatusDto.SonarChannelDto[].class,
        StreamDeckDto.class,
        StreamDeckDto.StreamDeckActionDto.class, StreamDeckDto.StreamDeckActionDto[].class,
        DisplayDto.class, DisplayDto[].class,
        PlatformResource.PlatformInfo.class,
        OverlayResource.OverlayLook.class,
        AutostartStateDto.class,
        PlatformLimitsDto.class,
        GnomeFocusDto.class,
        GnomeFocusRequestDto.class,
        PanelAccessDto.class,
        PanelAllowDto.class,
        PanelAllowDto.Outcome.class,
        AutostartRequestDto.class,
        LightingTraceStateDto.class,
        LightingTraceRequestDto.class,
        VoiceMeeterResource.VoiceMeeterParam[].class,
        SaveBackup.class,
        SaveBackup[].class,
        HistoryDto.class,
}, classNames = {
        // dbus-java looks up the class of a bus error by name; HostMpris recognizes a refused call by it.
        "org.freedesktop.dbus.errors.AccessDenied",

        // Eclipse Paho instantiates its logger reflectively in LoggerFactory.getLogger().
        "org.eclipse.paho.mqttv5.client.logging.JSR47Logger",
        // Paho resolves the transport for a URI scheme (tcp/ssl/ws/wss) through a ServiceLoader of
        // NetworkModuleFactory; the implementations must be reflectively instantiable in native.
        "org.eclipse.paho.mqttv5.client.internal.TCPNetworkModuleFactory",
        "org.eclipse.paho.mqttv5.client.internal.SSLNetworkModuleFactory",
        "org.eclipse.paho.mqttv5.client.websocket.WebSocketNetworkModuleFactory",
        "org.eclipse.paho.mqttv5.client.websocket.WebSocketSecureNetworkModuleFactory",

        // macOS menu bar icon: JNA looks up the callback method of each of these reflectively when AppKit calls
        // back for a menu item or the application delegate (package-private, hence by name).
        "com.getpcpanel.util.tray.mac.MacAppKit$ActionImp",
        "com.getpcpanel.util.tray.mac.MacAppKit$ReopenImp",
        "com.getpcpanel.util.tray.mac.MacAppKit$TerminateImp",
        // and when it runs what another thread handed to the main one.
        "com.getpcpanel.util.tray.mac.MacMainThread$TimerFired",
        "com.getpcpanel.util.tray.mac.MacMainThread$Work",

        // Carbon reports a global shortcut on macOS (package-private, hence by name).
        "com.getpcpanel.integration.keyboard.platform.osx.OsxShortcutKeys$HotKeyHandler",

        // JNA reflects the by-value NSPoint fields and constructor for media-key events.
        "com.getpcpanel.integration.keyboard.platform.osx.OsxSystemMediaKeys$Point",

        // macOS CoreAudio path (GET /api/audio/*, default-device switching). JNA reflectively
        // instantiates these Structures (no-arg constructor + field access). The CoreFoundation class
        // initializer itself builds a CFTypeID, so the whole jna-platform CoreFoundation inner-class
        // set must be reachable or the audio endpoints 500 in the native image with
        // MissingReflectionRegistrationError / "CFTypeID requires a public no-arg constructor" — even
        // though it works in JVM/dev. (The CoreFoundation JNA *proxy* is registered separately in
        // proxy-config.json.) Registering the full set avoids whack-a-mole across rebuilds.
        "com.sun.jna.platform.mac.CoreFoundation",
        "com.sun.jna.platform.mac.CoreFoundation$CFAllocatorRef",
        "com.sun.jna.platform.mac.CoreFoundation$CFArrayRef",
        "com.sun.jna.platform.mac.CoreFoundation$CFBooleanRef",
        "com.sun.jna.platform.mac.CoreFoundation$CFDataRef",
        "com.sun.jna.platform.mac.CoreFoundation$CFDictionaryRef",
        "com.sun.jna.platform.mac.CoreFoundation$CFDictionaryRef$ByReference",
        "com.sun.jna.platform.mac.CoreFoundation$CFIndex",
        "com.sun.jna.platform.mac.CoreFoundation$CFMutableDictionaryRef",
        "com.sun.jna.platform.mac.CoreFoundation$CFNumberRef",
        "com.sun.jna.platform.mac.CoreFoundation$CFNumberType",
        "com.sun.jna.platform.mac.CoreFoundation$CFStringRef",
        "com.sun.jna.platform.mac.CoreFoundation$CFStringRef$ByReference",
        "com.sun.jna.platform.mac.CoreFoundation$CFTypeID",
        "com.sun.jna.platform.mac.CoreFoundation$CFTypeRef",
        // The app window's JNA callbacks (package-private classes, hence by name): the COM handlers WebView2 calls
        // (Windows) and the GTK signal and idle handlers (Linux). JNA invokes their one method reflectively.
        "com.getpcpanel.appwindow.ComHandler$QueryInterfaceProc",
        "com.getpcpanel.appwindow.ComHandler$RefCountProc",
        "com.getpcpanel.appwindow.ComHandler$CompletedProc",
        "com.getpcpanel.appwindow.ComHandler$EventProc",
        "com.getpcpanel.appwindow.DesktopColorScheme$DBusSignalProc",
        "com.getpcpanel.appwindow.WebKitGtkWindow$SignalProc",
        "com.getpcpanel.appwindow.WebKitGtkWindow$SourceProc",
        // The picker window's JNA callbacks: GTK signal and idle handlers (Linux), AppKit action methods (macOS).
        "com.getpcpanel.picker.GtkPicker$SignalProc",
        "com.getpcpanel.picker.GtkPicker$SourceProc",
        "com.getpcpanel.picker.MacPicker$ActionImp",
        // JNA by-reference pointer types that appear in project Library method signatures. JNA
        // reflectively instantiates these via their public no-arg constructor when marshaling the
        // call, so each must be registered or the call throws IllegalArgumentException /
        // MissingReflectionRegistrationError in the native image (works fine in JVM/dev).
        //   - ByteByReference: CoreAudioLib.AudioObjectIsPropertySettable — reached by every macOS
        //     volume/mute write via CoreAudioWrapper.isSettable() (#105).
        //   - ShortByReference: LinuxX11.LibXext.DPMSInfo — the Linux display-power (DPMS) sleep check.
        //   - IntByReference: cross-platform — CoreAudioLib.AudioObjectGetPropertyData(Size) (macOS),
        //     LinuxX11.DPMSInfo/DPMSQueryExtension and LinuxKeyboard.XDisplayKeycodes/XGetKeyboardMapping
        //     (Linux), and the Windows EnumProcesses/GetWindowThreadProcessId lookup. Registered here (not
        //     in the Windows-only-named JnaWin32ReflectionConfig) so a future platform-gate of that class
        //     can't silently drop it on macOS/Linux.
        // PointerByReference is registered via reachability-metadata.json.
        // JnaPointerRegistrationCoverageTest guards this set so a new ByReference type in a Library
        // signature can't ship unregistered.
        "com.sun.jna.ptr.ByteByReference",
        "com.sun.jna.ptr.ShortByReference",
        "com.sun.jna.ptr.IntByReference",
        //   - FloatByReference: IAudioMeterInformation::GetPeakValue and IAudioEndpointVolume::GetMasterVolumeLevel in
        //     WindowsAudioLevelMeter. Those are raw COM vtable calls, not Library methods, so the coverage test
        //     above cannot see them.
        "com.sun.jna.ptr.FloatByReference",
})
public class NativeImageConfig {
    private NativeImageConfig() {
    }
}
