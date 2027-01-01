/* tslint:disable */
/* eslint-disable */

export interface AddDeejDeviceDto {
    baud?: number;
    name?: string;
    noiseReduction?: string;
    port: string;
}

export interface AddMapleDeviceDto {
    name?: string;
    port: string;
}

export interface AddMidiDeviceDto {
    templateId?: string;
}

export interface AddVirtualDeviceDto {
    name?: string;
    setupId?: string;
    templateId?: string;
}

export interface AgentAppDto {
    connected: boolean;
    file: string;
    found: boolean;
    id: string;
    name: string;
    signIn: string;
}

export interface AgentDto {
    id: string;
    lastUsed?: Date;
    name: string;
    readValues: boolean;
    runActions: boolean;
    since: Date;
}

export interface AgentRequestDto {
    agent: string;
    details: string[];
    id: string;
    kind: Kind;
    summary: string;
}

export interface AgentStateDto {
    address: string;
    agents: AgentDto[];
    enabled: boolean;
}

export interface AnalogBand {
    color?: string;
    commands?: Commands;
    end: number;
    start: number;
}

export interface AnalogBandsCommandModule extends CommandModule {
}

export interface AnalogInputSpec {
    hasButton: boolean;
    id: string;
    index: number;
    kind: AnalogKind;
    label: string;
    lightOutputIndex?: number;
    sourceMax: number;
    sourceMin: number;
}

export interface AnalogOutputSpec {
    id: string;
    index: number;
    label: string;
    max: number;
    min: number;
}

export interface AutostartRequestDto {
    enabled: boolean;
}

export interface AutostartStateDto {
    elevatedTask: boolean;
    elevatedTaskUnsafe: boolean;
    enabled: boolean;
    supported: boolean;
}

export interface BandTransition {
    band: number;
    changed: boolean;
    fire: boolean;
}

export interface Bank {
    buttonData?: Commands;
    dblButtonData?: Commands;
    dialData?: Commands;
    holdButtonData?: Commands;
    id: string;
    name?: string;
    releaseButtonData?: Commands;
}

export interface BrightnessOwner {
    analogIndex?: number;
    profile?: string;
    source: BrightnessSource;
}

export interface BugReportRequest {
    consoleEntries?: ClientLogEntry[];
    deviceSerial?: string;
    expected: string;
    failedRequests?: ClientRequestFailure[];
    includeClientDiagnostics: boolean;
    includeLog: boolean;
    includeProfile: boolean;
    includeSystemInfo: boolean;
    steps: string;
    summary: string;
}

export interface BugReportResponse {
    fileName: string;
    issueUrl: string;
    path: string;
}

export interface ButtonAction {
    overlayText?: string;
}

export interface ClientLogEntry {
    level: string;
    message: string;
    stack?: string;
    timestamp: number;
}

export interface ClientRequestFailure {
    method: string;
    responseSnippet?: string;
    status: number;
    statusText?: string;
    timestamp: number;
    url: string;
}

export interface ClipboardCommandModule extends CommandModule {
}

export interface Command {
    _type: "com.getpcpanel.commands.command.CommandNoOp" | "mqtt.publish" | "osc.send" | "output.http-request" | "analogbands.ranges" | "analogbands.change" | "analogbands.steps" | "clipboard.set" | "device.brightness" | "device.show-controls" | "device.show-virtual" | "dial.set-value" | "discord.join-voice" | "discord.leave-voice" | "discord.mute" | "discord.screen-share" | "discord.select-user" | "discord.selected-user-mute" | "discord.selected-user-volume" | "discord.self-deafen" | "com.getpcpanel.discord.command.CommandDiscordSelfInputVolume" | "com.getpcpanel.discord.command.CommandDiscordSelfMute" | "com.getpcpanel.discord.command.CommandDiscordSelfOutputVolume" | "discord.toggle-video" | "com.getpcpanel.discord.command.CommandDiscordUserMute" | "com.getpcpanel.discord.command.CommandDiscordUserVolume" | "discord.volume" | "display.brightness" | "display.off" | "homeassistant.action" | "homeassistant.value" | "keyboard.keystroke" | "keyboard.media" | "obs.action" | "obs.mute-source" | "obs.set-scene" | "obs.set-source-volume" | "profile.switch" | "profile.select-bank" | "program.end-program" | "program.run" | "program.shortcut" | "sonar.mute" | "sonar.volume" | "streamdeck.action" | "voicemeeter.advanced" | "voicemeeter.advanced-button" | "com.getpcpanel.commands.command.CommandVoiceMeeterBasic" | "com.getpcpanel.commands.command.CommandVoiceMeeterBasicButton" | "volume.app-output" | "com.getpcpanel.commands.command.CommandVolumeApplicationDeviceToggle" | "volume.default-device" | "volume.default-device-advanced" | "volume.default-device-toggle" | "com.getpcpanel.commands.command.CommandVolumeDefaultDeviceToggleAdvanced" | "volume.device" | "volume.device-mute" | "volume.focus" | "volume.focus-mute" | "volume.process" | "volume.process-mute" | "volume.choose-app" | "volume.focus-to-dial" | "wavelink.add-focus-to-channel" | "wavelink.change-level" | "wavelink.change-mute" | "com.getpcpanel.wavelink.command.CommandWaveLinkChannelEffect" | "wavelink.main-output" | "webui.open";
}

export interface CommandAnalogBands extends Command, DialAction {
    _type: "analogbands.ranges";
    bands?: AnalogBand[];
    wrap?: boolean;
}

export interface CommandBrightness extends Command, DialAction {
    _type: "device.brightness";
}

export interface CommandChangeActions extends Command, DialAction {
    _type: "analogbands.change";
    commands?: Commands;
    throttleMs?: number;
}

export interface CommandConverter {
}

export interface CommandDiscord extends Command {
    _type: "discord.join-voice" | "discord.leave-voice" | "discord.mute" | "discord.screen-share" | "discord.select-user" | "discord.selected-user-mute" | "discord.selected-user-volume" | "discord.self-deafen" | "com.getpcpanel.discord.command.CommandDiscordSelfInputVolume" | "com.getpcpanel.discord.command.CommandDiscordSelfMute" | "com.getpcpanel.discord.command.CommandDiscordSelfOutputVolume" | "discord.toggle-video" | "com.getpcpanel.discord.command.CommandDiscordUserMute" | "com.getpcpanel.discord.command.CommandDiscordUserVolume" | "discord.volume";
}

export interface CommandDiscordJoinVoice extends CommandDiscord, ButtonAction {
    _type: "discord.join-voice";
    channelId?: string;
    channelName?: string;
}

export interface CommandDiscordLeaveVoice extends CommandDiscord, ButtonAction {
    _type: "discord.leave-voice";
}

export interface CommandDiscordMute extends CommandDiscord, ButtonAction {
    _type: "discord.mute";
    muteType?: MuteType;
    target?: string;
}

export interface CommandDiscordScreenShare extends CommandDiscord, ButtonAction {
    _type: "discord.screen-share";
    mode?: Mode;
    processName?: string[];
}

export interface CommandDiscordSelectedUserMute extends CommandDiscord, DeviceAction, StateReadable {
    _type: "discord.selected-user-mute";
    control?: number;
    muteType?: MuteType;
}

export interface CommandDiscordSelectedUserVolume extends CommandDiscord, DialAction, LevelReadable, DisplayText {
    _type: "discord.selected-user-volume";
    clearMuteOnChange: boolean;
    muteAtZero: boolean;
}

export interface CommandDiscordSelectUser extends CommandDiscord, DeviceAction {
    _type: "discord.select-user";
    control?: number;
    step?: string;
}

export interface CommandDiscordSelfDeafen extends CommandDiscord, ButtonAction {
    _type: "discord.self-deafen";
    muteType?: MuteType;
}

export interface CommandDiscordSelfInputVolume extends CommandDiscord, DialAction {
    _type: "com.getpcpanel.discord.command.CommandDiscordSelfInputVolume";
    unmuteOnChange: boolean;
}

export interface CommandDiscordSelfMute extends CommandDiscord, ButtonAction {
    _type: "com.getpcpanel.discord.command.CommandDiscordSelfMute";
    muteType?: MuteType;
}

export interface CommandDiscordSelfOutputVolume extends CommandDiscord, DialAction {
    _type: "com.getpcpanel.discord.command.CommandDiscordSelfOutputVolume";
    undeafenOnChange: boolean;
}

export interface CommandDiscordToggleVideo extends CommandDiscord, ButtonAction {
    _type: "discord.toggle-video";
}

export interface CommandDiscordUserMute extends CommandDiscord, ButtonAction {
    _type: "com.getpcpanel.discord.command.CommandDiscordUserMute";
    muteType?: MuteType;
    username?: string;
}

export interface CommandDiscordUserVolume extends CommandDiscord, DialAction {
    _type: "com.getpcpanel.discord.command.CommandDiscordUserVolume";
    username?: string;
}

export interface CommandDiscordVolume extends CommandDiscord, DialAction, LevelReadable {
    _type: "discord.volume";
    clearMuteOnChange: boolean;
    muteAtZero: boolean;
    target?: string;
}

export interface CommandDisplayBrightness extends Command, DialAction, LevelReadable {
    _type: "display.brightness";
    displays?: string[];
}

export interface CommandDisplaysOff extends Command, ButtonAction {
    _type: "display.off";
    displays?: string[];
}

export interface CommandEndProgram extends Command, ButtonAction {
    _type: "program.end-program";
    apps?: string[];
    name?: string;
    specific: boolean;
}

export interface CommandHomeAssistant extends Command {
    _type: "homeassistant.action" | "homeassistant.value";
    server?: string;
}

export interface CommandHomeAssistantAction extends CommandHomeAssistant, ButtonAction, StateReadable {
    _type: "homeassistant.action";
    action: string;
    readEntity?: string;
}

export interface CommandHomeAssistantValue extends CommandHomeAssistant, DialAction, LevelReadable, SteppedOutput {
    _type: "homeassistant.value";
    action: string;
    formula?: string;
    readAttribute?: string;
    readEntity?: string;
}

export interface CommandHttpRequest extends CommandValueOutput {
    _type: "output.http-request";
    body?: string;
    headers?: string;
    method: string;
    readProperty?: string;
    readUrl?: string;
    url: string;
}

export interface CommandKeystroke extends Command, ButtonAction {
    _type: "keyboard.keystroke";
    keystroke: string;
    text: string;
    type: KeystrokeType;
}

export interface CommandMedia extends Command, ButtonAction, StateReadable {
    _type: "keyboard.media";
    apps: string[];
    button: VolumeButton;
    spotify: boolean;
}

export interface CommandModule {
}

export interface CommandMqttPublish extends CommandValueOutput {
    _type: "mqtt.publish";
    payload: string;
    readProperty?: string;
    readTopic?: string;
    topic: string;
}

export interface CommandNoOp extends Command, ButtonAction, DialAction {
    _type: "com.getpcpanel.commands.command.CommandNoOp";
}

export interface CommandObs extends Command {
    _type: "obs.action" | "obs.mute-source" | "obs.set-scene" | "obs.set-source-volume";
}

export interface CommandObsAction extends CommandObs, ButtonAction, StateReadable {
    _type: "obs.action";
    action: ObsActionType;
}

export interface CommandObsMuteSource extends CommandObs, ButtonAction {
    _type: "obs.mute-source";
    source: string;
    type: MuteType;
}

export interface CommandObsSetScene extends CommandObs, ButtonAction {
    _type: "obs.set-scene";
    scene: string;
}

export interface CommandObsSetSourceVolume extends CommandObs, DialAction {
    _type: "obs.set-source-volume";
    muteAtZero: boolean;
    sourceName: string;
    unMuteOnVolumeChange: boolean;
}

export interface CommandOpenWebUi extends Command, ButtonAction {
    _type: "webui.open";
}

export interface CommandOscSend extends CommandValueOutput {
    _type: "osc.send";
    address: string;
    readAddress?: string;
}

export interface CommandProfile extends Command, DeviceAction, StateReadable {
    _type: "profile.switch";
    profile?: string;
}

export interface CommandRun extends Command, ButtonAction {
    _type: "program.run";
    command: string;
}

export interface Commands {
    commands: Command[];
    type?: CommandsType;
}

export interface CommandSelectBank extends Command, DeviceAction, StateReadable {
    _type: "profile.select-bank";
    bank?: string;
}

export interface CommandSetClipboard extends Command, ButtonAction {
    _type: "clipboard.set";
    text: string;
}

export interface CommandSetDialValue extends Command, DeviceAction, DialAction {
    _type: "dial.set-value";
    commands?: Commands;
    toggleBack: boolean;
    value: number;
}

export interface CommandShortcut extends Command, ButtonAction {
    _type: "program.shortcut";
    focusApp?: string;
    focusIfRunning: boolean;
    leaveIfRunning: boolean;
    minimizeIfFocused: boolean;
    program?: string;
    shortcut: string;
}

export interface CommandShowControls extends Command, DeviceAction {
    _type: "device.show-controls";
    seconds?: number;
    size?: number;
    whileHeld: boolean;
}

export interface CommandShowVirtualDevice extends Command, DeviceAction {
    _type: "device.show-virtual";
    device?: string;
    place?: Place;
    seconds?: number;
    size?: number;
    whileHeld: boolean;
}

export interface CommandSonar extends Command {
    _type: "sonar.mute" | "sonar.volume";
    channel: SonarChannel;
    mix: SonarMixSelection;
}

export interface CommandSonarMute extends CommandSonar, ButtonAction {
    _type: "sonar.mute";
    muteType: MuteType;
}

export interface CommandSonarVolume extends CommandSonar, DialAction, LevelReadable {
    _type: "sonar.volume";
    muteAtZero: boolean;
    unMuteOnVolumeChange: boolean;
}

export interface CommandStepActions extends Command, DialAction {
    _type: "analogbands.steps";
    down?: Commands;
    stepsPerTurn?: number;
    up?: Commands;
}

export interface CommandStreamDeckAction extends Command, ButtonAction {
    _type: "streamdeck.action";
    actionId: string;
    actionName: string;
}

export interface CommandValueOutput extends Command, DialAction, ButtonAction, SteppedOutput {
    _type: "mqtt.publish" | "osc.send" | "output.http-request";
    formula?: string;
}

export interface CommandVoiceMeeter extends Command {
    _type: "voicemeeter.advanced" | "voicemeeter.advanced-button" | "com.getpcpanel.commands.command.CommandVoiceMeeterBasic" | "com.getpcpanel.commands.command.CommandVoiceMeeterBasicButton";
}

export interface CommandVoiceMeeterAdvanced extends CommandVoiceMeeter, DialAction {
    _type: "voicemeeter.advanced";
    ct: DialControlMode;
    fullParam: string;
}

export interface CommandVoiceMeeterAdvancedButton extends CommandVoiceMeeter, ButtonAction {
    _type: "voicemeeter.advanced-button";
    bt: ButtonControlMode;
    fullParam: string;
    stringValue?: string;
}

export interface CommandVoiceMeeterBasic extends CommandVoiceMeeter, DialAction {
    _type: "com.getpcpanel.commands.command.CommandVoiceMeeterBasic";
    ct: ControlType;
    dt: DialType;
    index: number;
    muteAtZero: boolean;
    unMuteOnVolumeChange: boolean;
}

export interface CommandVoiceMeeterBasicButton extends CommandVoiceMeeter, ButtonAction {
    _type: "com.getpcpanel.commands.command.CommandVoiceMeeterBasicButton";
    bt: ButtonType;
    ct: ControlType;
    index: number;
}

export interface CommandVolume extends Command {
    _type: "volume.app-output" | "com.getpcpanel.commands.command.CommandVolumeApplicationDeviceToggle" | "volume.default-device" | "volume.default-device-advanced" | "volume.default-device-toggle" | "com.getpcpanel.commands.command.CommandVolumeDefaultDeviceToggleAdvanced" | "volume.device" | "volume.device-mute" | "volume.focus" | "volume.focus-mute" | "volume.process" | "volume.process-mute";
}

export interface CommandVolumeApplicationDeviceToggle extends CommandVolume, ButtonAction {
    _type: "com.getpcpanel.commands.command.CommandVolumeApplicationDeviceToggle";
    currentIdx: number;
    devices: DeviceSet[];
    followFocus: boolean;
    processes: string[];
}

export interface CommandVolumeAppOutput extends CommandVolume, ButtonAction {
    _type: "volume.app-output";
    device?: string;
    processName?: string[];
}

export interface CommandVolumeChooseApp extends Command, DeviceAction {
    _type: "volume.choose-app";
    control: number;
    integrations: boolean;
    mode: ChooseAppMode;
    pickup: boolean;
    step: number;
    stepsPerRow: number;
}

export interface CommandVolumeDefaultDevice extends CommandVolume, ButtonAction {
    _type: "volume.default-device";
    deviceId: string;
}

export interface CommandVolumeDefaultDeviceAdvanced extends CommandVolume, ButtonAction {
    _type: "volume.default-device-advanced";
    communicationPb: string;
    communicationPbName?: string;
    communicationRec: string;
    communicationRecName?: string;
    mediaPb: string;
    mediaPbName?: string;
    mediaRec: string;
    mediaRecName?: string;
    name: string;
}

export interface CommandVolumeDefaultDeviceAdvancedBuilder {
}

export interface CommandVolumeDefaultDeviceToggle extends CommandVolume, ButtonAction {
    _type: "volume.default-device-toggle";
    currentIdx: number;
    devices: string[];
}

export interface CommandVolumeDefaultDeviceToggleAdvanced extends CommandVolume, ButtonAction {
    _type: "com.getpcpanel.commands.command.CommandVolumeDefaultDeviceToggleAdvanced";
    currentIdx: number;
    devices: DeviceSet[];
}

export interface CommandVolumeDevice extends CommandVolume, DialAction, LevelReadable {
    _type: "volume.device";
    deviceId: string;
    muteAtZero: boolean;
    unMuteOnVolumeChange: boolean;
}

export interface CommandVolumeDeviceMute extends CommandVolume, ButtonAction {
    _type: "volume.device-mute";
    deviceId: string;
    muteType: MuteType;
}

export interface CommandVolumeFocus extends CommandVolume, DialAction, LevelReadable, FocusDependent {
    _type: "volume.focus";
    muteAtZero: boolean;
    unMuteOnVolumeChange: boolean;
}

export interface CommandVolumeFocusMute extends CommandVolume, ButtonAction, FocusDependent {
    _type: "volume.focus-mute";
    muteType: MuteType;
}

export interface CommandVolumeFocusToDial extends Command, DeviceAction {
    _type: "volume.focus-to-dial";
    control: number;
    mode: FocusAppMode;
}

export interface CommandVolumeProcess extends CommandVolume, DialAction, LevelReadable {
    _type: "volume.process";
    device: string;
    muteAtZero: boolean;
    processName: string[];
    unMuteOnVolumeChange: boolean;
}

export interface CommandVolumeProcessMute extends CommandVolume, ButtonAction {
    _type: "volume.process-mute";
    device?: string;
    muteType: MuteType;
    processName: string[];
}

export interface CommandWaveLink extends Command {
    _type: "wavelink.add-focus-to-channel" | "wavelink.change-level" | "wavelink.change-mute" | "com.getpcpanel.wavelink.command.CommandWaveLinkChannelEffect" | "wavelink.main-output";
}

export interface CommandWaveLinkAddFocusToChannel extends CommandWaveLink, ButtonAction {
    _type: "wavelink.add-focus-to-channel";
    id?: string;
    name?: string;
}

export interface CommandWaveLinkChange extends CommandWaveLink {
    _type: "wavelink.change-level" | "wavelink.change-mute";
    commandType: WaveLinkCommandTarget;
    id1?: string;
    id2?: string;
}

export interface CommandWaveLinkChangeLevel extends CommandWaveLinkChange, DialAction, LevelReadable {
    _type: "wavelink.change-level";
    muteAtZero: boolean;
    unMuteOnVolumeChange: boolean;
}

export interface CommandWaveLinkChangeMute extends CommandWaveLinkChange, ButtonAction {
    _type: "wavelink.change-mute";
    muteType: MuteType;
}

export interface CommandWaveLinkChannelEffect extends CommandWaveLink, ButtonAction {
    _type: "com.getpcpanel.wavelink.command.CommandWaveLinkChannelEffect";
    channelId?: string;
    channelName?: string;
    effectId?: string;
    effectName?: string;
    toggleType: MuteType;
}

export interface CommandWaveLinkMainOutput extends CommandWaveLink, ButtonAction {
    _type: "wavelink.main-output";
    id?: string;
    name?: string;
}

export interface ControlAssignmentsUpdateDto {
    analog?: Commands;
    banks?: ControlBanks;
    button?: Commands;
    dblButton?: Commands;
    holdButton?: Commands;
    knobSetting?: KnobSetting;
    releaseButton?: Commands;
}

export interface ControlBanks {
    banks: Bank[];
    firstName?: string;
}

export interface ControlFace {
    icon?: string;
    text?: string;
}

export interface CopiedLook {
    kind?: string;
    lines: NotificationAlert[];
}

export interface CopyActionsRequest {
    actions: Commands;
    serial: string;
}

export interface CurveDefinition {
    amount: number;
    id: string;
    mode?: CurveMode;
    name?: string;
    points?: CurvePoint[];
}

export interface CurvePoint {
    x: number;
    y: number;
}

export interface Decoration {
    align?: string;
    color?: string;
    h: number;
    index: number;
    kind: string;
    picture?: string;
    rotation?: number;
    size?: number;
    text?: string;
    w: number;
    x: number;
    y: number;
}

export interface DeviceAction {
}

export interface DeviceActionParameters {
    device: string;
}

export interface DeviceCommandModule extends CommandModule {
}

export interface DeviceDescriptor {
    analogInputs: AnalogInputSpec[];
    analogOutputs: AnalogOutputSpec[];
    deviceKindId: string;
    digitalInputs: DigitalInputSpec[];
    displayName: string;
    globalLighting?: GlobalLightingSpec;
    layout?: DeviceLayout;
    lightOutputs: LightOutputSpec[];
    providerId: string;
}

export interface DeviceDto {
    analogCount: number;
    buttonCount: number;
    connected: boolean;
    currentProfile: string;
    descriptor?: DeviceDescriptor;
    deviceType?: DeviceType;
    displayName: string;
    hasLogoLed: boolean;
    profiles: string[];
    serial: string;
}

export interface DeviceLayout {
    decorations?: Decoration[];
    functions?: Function[];
    height: number;
    items: Item[];
    width: number;
}

export interface DeviceSet {
    communicationPlayback: string;
    communicationRecord: string;
    mediaPlayback: string;
    mediaRecord: string;
    name: string;
}

export interface DeviceSnapshotDto extends WsEvent {
    activeBank?: string;
    analogCount: number;
    analogValues: number[];
    baseLayerSnapshot?: ProfileSnapshotDto;
    brightnessOwner?: BrightnessOwner;
    buttonCount: number;
    connected: boolean;
    currentProfile: string;
    currentProfileSnapshot: ProfileSnapshotDto;
    descriptor: DeviceDescriptor;
    deviceType: string;
    dialColors: string[];
    displayName: string;
    function: string;
    hasLogoLed: boolean;
    lightingConfig: LightingConfig;
    logoColor: string;
    notifications: { [index: string]: NotificationAlert[] };
    notificationShow: { [index: string]: NotificationShow };
    outputFaces: { [index: string]: ControlFace };
    outputFollowing: number[];
    outputLevels: { [index: string]: number };
    outputLights: { [index: string]: string };
    outputTexts: { [index: string]: ShownText };
    profiles: string[];
    serial: string;
    sliderColors: string[][];
    sliderLabelColors: string[];
    type: "device_snapshot";
}

export interface DialAction {
    dialParams?: DialCommandParams;
    invert: boolean;
}

export interface DialActionParameters {
    device: string;
    dial: DialValue;
    initial: boolean;
}

export interface DialCommandParams {
    curve?: string;
    invert: boolean;
    moveEnd?: number;
    moveStart?: number;
    step?: number;
}

export interface DialValue {
    settings: DialValueCalculator;
    value: number;
}

export interface DialValueCalculator {
}

export interface DialValueCommandModule extends CommandModule {
}

export interface DigitalInputSpec {
    id: string;
    index: number;
    label: string;
    standalone: boolean;
}

export interface DiscordAuth {
    accessToken?: string;
    expiresAtEpochMs?: number;
    refreshToken?: string;
    scope?: string;
    userId?: string;
    userName?: string;
}

export interface DiscordCommandModule extends CommandModule {
}

export interface DiscordSeenUser {
    displayName: string;
    id: string;
    username: string;
}

export interface DiscordSettings {
    clientId?: string;
    clientSecret?: string;
    enabled: boolean;
    redirectUri?: string;
}

export interface DiscordStatusDto {
    authenticated: boolean;
    authorized: boolean;
    connected: boolean;
    enabled: boolean;
    lastError?: string;
    user?: string;
}

export interface DiscordUserDto {
    displayName: string;
    friend: boolean;
    id: string;
    inVoice: boolean;
    username: string;
}

export interface DiscordVoiceChannelDto {
    guildName: string;
    id: string;
    name: string;
}

export interface DisplayColors {
    background?: string;
    text?: string;
}

export interface DisplayCommandModule extends CommandModule {
}

export interface DisplayDto {
    id: string;
    name: string;
}

export interface DisplayText {
}

export interface EngineCommandModule extends CommandModule {
}

export interface FocusDependent {
}

export interface FocusVolumeOverride {
    includeSource: boolean;
    sources: string[];
    targets: FocusVolumeTarget[];
}

export interface FocusVolumeTarget {
    command: Command;
}

export interface Function {
    id: string;
    name: string;
}

export interface GlobalLightingSpec {
    brightnessMax: number;
    brightnessMin: number;
    firmwareAnimated: boolean;
    hasGlobalBrightness: boolean;
    supportedModes: string[];
}

export interface GlobalShortcut {
    device?: string;
    id: string;
    keys?: string;
    pressed?: Commands;
    released?: Commands;
}

export interface GnomeFocusDto {
    installed: boolean;
    running: boolean;
    supported: boolean;
    unavailable?: string;
}

export interface GnomeFocusRequestDto {
    installed: boolean;
}

export interface HistoryDto {
    canRedo: boolean;
    canUndo: boolean;
    changed: string[];
}

export interface HomeAssistantCommandModule extends CommandModule {
}

export interface HomeAssistantEntityDto {
    id: string;
    name: string;
}

export interface HomeAssistantServer {
    enabled: boolean;
    id: string;
    name: string;
    token?: string;
    url: string;
}

export interface HomeAssistantServerStatus {
    connected: boolean;
    enabled: boolean;
    id: string;
    name: string;
    url?: string;
    warning?: string;
}

export interface HomeAssistantSettings {
    availability: boolean;
    baseTopic: string;
    enableDiscovery: boolean;
}

export interface InputBinding {
    channel: number;
    encoding?: RelativeEncoding;
    number: number;
    reversed?: boolean;
    step?: number;
    type: InputType;
}

export interface InstalledAppDto {
    exe: string;
    icon?: string;
    name: string;
    program: string;
    target: string;
    webApp: boolean;
}

export interface Item {
    buttonColor?: string;
    controlId: string;
    follows?: number;
    h: number;
    hideLabel: boolean;
    icon?: string;
    index: number;
    inLight?: DisplayColors;
    kind: string;
    label: string;
    lightColor?: string;
    lines?: number;
    ringLeds?: number;
    rotation?: number;
    segments?: number;
    silent: boolean;
    steps: boolean;
    switchesTo?: string;
    w: number;
    worksIn?: string;
    x: number;
    y: number;
}

export interface KeyboardCommandModule extends CommandModule {
}

export interface KnobSetting {
    buttonDebounce: number;
    curve?: string;
    dblPressOverlayIcon: string;
    dblPressOverlayName: string;
    dblPressOverlaySeconds?: number;
    holdOverlayIcon: string;
    holdOverlayName: string;
    holdOverlaySeconds?: number;
    logarithmic: boolean;
    maxTrim: number;
    minTrim: number;
    overlayIcon: string;
    overlayName: string;
    overlaySeconds?: number;
    pressOverlayIcon: string;
    pressOverlayName: string;
    pressOverlaySeconds?: number;
    releaseOverlayIcon: string;
    releaseOverlayName: string;
    releaseOverlaySeconds?: number;
    turnOverlayIcon: string;
    turnOverlayName: string;
    turnOverlaySeconds?: number;
}

export interface LearnedSourceDto {
    binding: InputBinding;
    count: number;
    key: string;
    kind: string;
    lastValue: number;
}

export interface LevelReadable {
}

export interface LightingConfig {
    allColor: string;
    audioLevelCurve?: string;
    breathBrightness: number;
    breathHue: number;
    breathSpeed: number;
    globalBrightness: number;
    individualColors: string[];
    knobConfigs: SingleKnobLightingConfig[];
    lightingMode: LightingMode;
    logoConfig: SingleLogoLightingConfig;
    rainbowBrightness: number;
    rainbowPhaseShift: number;
    rainbowReverse: number;
    rainbowSpeed: number;
    rainbowVertical: number;
    sliderConfigs: SingleSliderLightingConfig[];
    sliderLabelConfigs: SingleSliderLabelLightingConfig[];
    visualizer?: VisualizerConfig;
    volumeBrightnessTrackingEnabled: boolean[];
    waveBounce: number;
    waveBrightness: number;
    waveHue: number;
    waveReverse: number;
    waveSpeed: number;
}

export interface LightingConfigBuilder {
}

export interface LightingTraceRequestDto {
    enabled: boolean;
}

export interface LightingTraceStateDto {
    enabled: boolean;
    file: string;
}

export interface LightOutputSpec {
    colorModel: LightColorModel;
    group: LightGroupKind;
    id: string;
    index: number;
    label: string;
    supportedElementModes: string[];
}

export interface MidiDeviceDto {
    connected: boolean;
    id: string;
    name: string;
    problem?: string;
    suggestions: MidiTemplateInfoDto[];
    templateId?: string;
}

export interface MidiDeviceStatusDto {
    disconnected: boolean;
    oneLight: { [index: string]: boolean };
    templateId?: string;
}

export interface MidiSwitchDto {
    on: boolean;
}

export interface MidiTemplateInfoDto {
    author?: string;
    builtIn: boolean;
    forScreen: boolean;
    id: string;
    name: string;
}

export interface MqttCommandModule extends CommandModule {
}

export interface MqttSettings {
    baseTopic: string;
    enabled: boolean;
    homeAssistant: HomeAssistantSettings;
    host: string;
    password: string;
    port: number;
    secure: boolean;
    username: string;
}

export interface NotificationAlert {
    app?: string;
    audioSource?: string;
    blink: boolean;
    blinkColor?: string;
    brightness?: number;
    color: string;
    condition?: string;
    disabled: boolean;
    effect?: AlertEffect;
    exceptApps?: string[];
    icon?: string;
    id?: string;
    level?: string;
    pattern?: string;
    periodMs?: number;
    source?: string;
    stopAfterSeconds?: number;
    target?: string;
    text?: string;
    trigger: AlertTrigger;
}

export interface NotificationAlertBuilder {
}

export interface NotificationShow {
    allInTurn: boolean;
    atOnce: boolean;
    turnSeconds?: number;
}

export interface ObsCommandModule extends CommandModule {
}

export interface OnboardingDto {
    changelogUrl: string;
    intent: string;
    version: string;
}

export interface OSCBinding {
    address: string;
    max: number;
    min: number;
    toggle: boolean;
}

export interface OscCommandModule extends CommandModule {
}

export interface OSCConnectionInfo {
    host: string;
    port: number;
}

export interface OutputCommandModule extends CommandModule {
}

export interface OutputDefaultDto {
    action?: Command;
    by: By;
    follows?: string;
    now?: string;
    output: Output;
}

export interface OutputSetting {
    audioSource?: string;
    condition?: string;
    icon?: string;
    level?: LevelSource;
    levelValue?: string;
    text?: string;
    zeroWhenMuted?: boolean;
}

export interface PanelAccessDto {
    attached: boolean;
    blocked: boolean;
}

export interface PanelAllowDto {
    outcome: Outcome;
}

export interface PlatformLimitsDto {
    lockAndSleep?: string;
    notifications?: string;
    screensOff?: string;
}

export interface ProcessDto {
    icon?: string;
    name: string;
    path: string;
    pid: number;
}

export interface ProfileCommandModule extends CommandModule {
}

export interface ProfileDto {
    isMainProfile: boolean;
    name: string;
}

export interface ProfileSettingsDto {
    activateApplications: string[];
    focusBackOnLost: boolean;
    isBaseLayer: boolean;
    isMainProfile: boolean;
    name: string;
}

export interface ProfileSnapshotDto {
    bankOrder: string[];
    banks: { [index: string]: ControlBanks };
    buttonData: { [index: string]: Commands };
    dblButtonData: { [index: string]: Commands };
    dialData: { [index: string]: Commands };
    holdButtonData: { [index: string]: Commands };
    knobSettings: { [index: string]: KnobSetting };
    name: string;
    notifications: { [index: string]: NotificationAlert[] };
    outputData: { [index: string]: OutputSetting };
    releaseButtonData: { [index: string]: Commands };
}

export interface ProgramCommandModule extends CommandModule {
}

export interface SaveBackup {
    name: string;
    size: number;
    timestamp: number;
}

export interface Sensor {
    group: string;
    id: string;
    name: string;
    unit: string;
    value: number;
}

export interface SensorLightConfig {
    high: string;
    low: string;
    max: number;
    mid: string;
    min: number;
    sensor?: string;
}

export interface SerialPortDto {
    description: string;
    port: string;
}

export interface SetMidiTemplateDto {
    templateId?: string;
}

export interface SettingsDto {
    appWindow: boolean;
    autoUpdate: boolean;
    checkForPreReleases: boolean;
    curves: CurveDefinition[];
    dblClickInterval: number;
    focusVolumeOverrides: FocusVolumeOverride[];
    forceVolume: boolean;
    holdInterval: number;
    homeAssistantDebounceMs?: number;
    homeAssistantServers: HomeAssistantServer[];
    mainUIIcons: boolean;
    mqtt: MqttSettings;
    newAppsAtDialLevel: boolean;
    newAppsAtDialLevelExceptions: string[];
    notificationLightsWhileLocked: boolean;
    obsAddress: string;
    obsEnabled: boolean;
    obsPassword: string;
    obsPort: string;
    openBrowserOnStartup: boolean;
    oscConnections: OSCConnectionInfo[];
    oscEnabled: boolean;
    oscListenPort: number;
    overlayBackgroundColor: string;
    overlayBarBackgroundColor: string;
    overlayBarColor: string;
    overlayBarCornerRounding?: number;
    overlayBarFollowsLight: boolean;
    overlayBarHeight?: number;
    overlayButtonFeedback: boolean;
    overlayContentPadding?: number;
    overlayControlsTheme: OverlayTheme;
    overlayDrawnByDesktop: boolean;
    overlayElementGap?: number;
    overlayEnabled: boolean;
    overlayFontBold: boolean;
    overlayFontFamily?: string;
    overlayIconSize?: number;
    overlayKnobSize?: number;
    overlayLightBackgroundColor: string;
    overlayLightBarBackgroundColor: string;
    overlayLightBarColor: string;
    overlayLightTakeoverMarkerColor: string;
    overlayLightTextColor: string;
    overlayPadding?: number;
    overlayPosition?: OverlayPosition;
    overlaySeconds?: number;
    overlayShowAppName: boolean;
    overlayShowIcon: boolean;
    overlayShowNumber: boolean;
    overlayTakeoverMarkerColor?: string;
    overlayTakeoverMarkerHeight?: number;
    overlayTakeoverMarkerRounding?: number;
    overlayTakeoverMarkerWidth?: number;
    overlayTakeoverText: boolean;
    overlayTextColor: string;
    overlayTextSize?: number;
    overlayTheme: OverlayTheme;
    overlayUseLog: boolean;
    overlayWidth?: number;
    overlayWindowCornerRounding: number;
    preventClickWhenDblClick: boolean;
    preventSliderTwitchDelay?: number;
    sendOnlyIfDelta?: number;
    shortcuts: GlobalShortcut[];
    skipControlledFocusApps: boolean;
    sleepDetectionEnabled: boolean;
    sliderRollingAverage?: number;
    softTakeoverKnobs: boolean;
    softTakeoverSliders: boolean;
    startupAnimation: boolean;
    startupVersionCheck: boolean;
    streamDeckEnabled: boolean;
    theme?: UiTheme;
    visualizerWhileLocked: boolean;
    voicemeeterEnabled: boolean;
    voicemeeterPath: string;
    windowTitles: boolean;
    workaroundsOnlySliders: boolean;
}

export interface SetupExport {
    discordNames: string[];
    json: string;
    review: string[];
}

export interface SetupExportRequest {
    author?: string;
    description?: string;
    keepDiscord: boolean;
    keepNotifications: boolean;
    name: string;
    profile: string;
}

export interface SetupPreview {
    author?: string;
    controls: number;
    description?: string;
    name: string;
    notifications: number;
    runs: string[];
    skipped: string[];
}

export interface ShareLinkDto {
    fits: boolean;
    url: string;
}

export interface ShareRequest {
    description?: string;
    json: string;
    title: string;
}

export interface ShortcutRecordingDto {
    recording: boolean;
}

export interface ShortcutsDto {
    desktop?: string;
    states: ShortcutStateDto[];
    unavailable?: string;
}

export interface ShortcutStateDto {
    id: string;
    keys?: string;
    status: ShortcutStatus;
}

export interface ShownText {
    digits: number[];
    lines: string[];
}

export interface SingleKnobLightingConfig {
    audioLevelSource?: string;
    color1: string;
    color2: string;
    mode: SINGLE_KNOB_MODE;
    muteOverrideColor?: string;
    muteOverrideDeviceOrFollow?: string;
    sensor?: SensorLightConfig;
}

export interface SingleLogoLightingConfig {
    audioLevelSource?: string;
    brightness: number;
    color: string;
    hue: number;
    mode: SINGLE_LOGO_MODE;
    sensor?: SensorLightConfig;
    speed: number;
}

export interface SingleSliderLabelLightingConfig {
    color: string;
    followSlider?: boolean;
    mode: SINGLE_SLIDER_LABEL_MODE;
    muteOverrideColor: string;
    muteOverrideDeviceOrFollow: string;
    sensor?: SensorLightConfig;
}

export interface SingleSliderLightingConfig {
    audioLevelSource?: string;
    color1: string;
    color2: string;
    mode: SINGLE_SLIDER_MODE;
    muteOverrideColor: string;
    muteOverrideDeviceOrFollow: string;
    sensor?: SensorLightConfig;
}

export interface SonarChannelDto {
    channel: string;
    mix?: string;
    muted: boolean;
    volume: number;
}

export interface SonarCommandModule extends CommandModule {
}

export interface SonarSettings {
    enabled: boolean;
    updatesPerSecond?: number;
}

export interface SonarStatusDto {
    channels: SonarChannelDto[];
    enabled: boolean;
    mode?: string;
    ready: boolean;
}

export interface StarterSetupDto {
    description?: string;
    id: string;
    name: string;
    target: string;
}

export interface StateReadable {
}

export interface StepNowDto {
    received: boolean;
    value?: number;
}

export interface SteppedOutput {
    max?: number;
    min?: number;
    stepValue?: number;
    wrap?: boolean;
}

export interface StreamDeckActionDto {
    description: string;
    id: string;
    name: string;
    position: string;
    state: number;
    states: string[];
}

export interface StreamDeckCommandModule extends CommandModule {
}

export interface StreamDeckDto {
    actions: StreamDeckActionDto[];
    state: StreamDeckState;
}

export interface TemplateCatalogDto {
    items: TemplateVariableDto[];
    path: string;
}

export interface TemplateMatchDto {
    description?: string;
    group: string;
    insert: string;
    kind: string;
    property: string;
    title: string;
    value?: string;
}

export interface TemplatePartDto {
    expression: string;
    label: string;
    value?: string;
}

export interface TemplatePreviewDto {
    digits?: number[];
    error?: string;
    literalTags: string[];
    output: string;
    parts: TemplatePartDto[];
    problems: TemplateProblemDto[];
    verdict?: string;
}

export interface TemplatePreviewRequestDto {
    condition?: boolean;
    control: number;
    curve?: string;
    formula?: string;
    max?: number;
    min?: number;
    serial?: string;
    slot?: string;
    source: string;
}

export interface TemplateProblemDto {
    end: number;
    fix?: string;
    fixLabel?: string;
    kind: string;
    message: string;
    start: number;
    text: string;
}

export interface TemplateVariableDto {
    description?: string;
    insert: string;
    kind: string;
    label?: string;
    name: string;
    value?: string;
}

export interface VirtualDeviceDto {
    id: string;
    templateId: string;
}

export interface VirtualDeviceShortcutDto {
    id?: string;
    keys?: string;
    show: CommandShowVirtualDevice;
    suggested: string;
}

export interface VirtualDeviceShortcutUpdateDto {
    keys?: string;
    show?: CommandShowVirtualDevice;
}

export interface VirtualFunctionDto {
    function: string;
}

export interface VirtualInputDto {
    control: number;
    kind: Gesture;
    value?: number;
}

export interface VisualizerConfig {
    highColor?: string;
    lights: string[];
    lightsMode?: LightsMode;
    lowColor?: string;
    sources: VisualizerSource[];
    style: VisualizerStyle;
    when: VisualizerWhen;
}

export interface VisualizerSource {
    app?: string;
    device?: string;
    kind: SourceKind;
}

export interface VoiceMeeterCommandModule extends CommandModule {
}

export interface VolumeCommandModule extends CommandModule {
}

export interface WaveLinkAppDto {
    id: string;
    name: string;
}

export interface WaveLinkChannelDto {
    apps: WaveLinkAppDto[];
    effects: WaveLinkEffectDto[];
    id: string;
    image?: string;
    mixes: WaveLinkMixDto[];
    name?: string;
    type?: string;
}

export interface WaveLinkCommandModule extends CommandModule {
}

export interface WaveLinkEffectDto {
    id: string;
    isEnabled: boolean;
    name?: string;
}

export interface WaveLinkInputDto {
    id: string;
    name?: string;
}

export interface WaveLinkMixDto {
    id: string;
    image?: string;
    name?: string;
}

export interface WaveLinkOutputDto {
    id: string;
    name?: string;
}

export interface WaveLinkResponseDto {
    channels: WaveLinkChannelDto[];
    connected: boolean;
    inputs: WaveLinkInputDto[];
    mixes: WaveLinkMixDto[];
    outputs: WaveLinkOutputDto[];
}

export interface WaveLinkSettings {
    controlledVolumePercent?: number;
    enabled: boolean;
    enforceControlledVolume: boolean;
    focusVolumeRedirect?: boolean;
}

export interface WebUiCommandModule extends CommandModule {
}

export interface WsAgentRequestsEvent extends WsEvent {
    requests: AgentRequestDto[];
    type: "agent_requests";
}

export interface WsAlertsLitEvent extends WsEvent {
    showing: string[];
    type: "alerts_lit";
    waiting: string[];
}

export interface WsAssignmentChangedEvent extends WsEvent {
    commands: Commands;
    index: number;
    kind: Kinds;
    profile: string;
    serial: string;
    type: "assignment_changed";
}

export interface WsBankChangedEvent extends WsEvent {
    activeBank?: string;
    serial: string;
    type: "bank_changed";
}

export interface WsBanksChangedEvent extends WsEvent {
    banks?: ControlBanks;
    index: number;
    profile: string;
    serial: string;
    type: "banks_changed";
}

export interface WsBrightnessOwnerEvent extends WsEvent {
    owner?: BrightnessOwner;
    serial: string;
    type: "brightness_owner";
}

export interface WsButtonEvent extends WsEvent {
    button: number;
    pressed: boolean;
    serial: string;
    type: "button_press";
}

export interface WsControlPositionEvent extends WsEvent {
    index: number;
    serial: string;
    type: "control_position";
    value: number;
}

export interface WsControlSettingChangedEvent extends WsEvent {
    index: number;
    profile: string;
    serial: string;
    settings: KnobSetting;
    type: "control_setting_changed";
}

export interface WsDeviceConnectedEvent extends WsEvent {
    deviceSnapshot: DeviceSnapshotDto;
    type: "device_connected";
}

export interface WsDeviceDisconnectedEvent extends WsEvent {
    serial: string;
    type: "device_disconnected";
}

export interface WsDeviceOrderEvent extends WsEvent {
    serials: string[];
    type: "device_order";
}

export interface WsDeviceRemovedEvent extends WsEvent {
    serial: string;
    type: "device_removed";
}

export interface WsDeviceRenamedEvent extends WsEvent {
    displayName: string;
    serial: string;
    type: "device_renamed";
}

export interface WsEvent {
    type: "device_snapshot" | "agent_requests" | "alerts_lit" | "assignment_changed" | "bank_changed" | "banks_changed" | "brightness_owner" | "button_press" | "control_position" | "control_setting_changed" | "device_connected" | "device_disconnected" | "device_order" | "device_removed" | "device_renamed" | "history_changed" | "integration_status" | "knob_rotate" | "lighting_changed" | "new_version_available" | "output_changed" | "output_following" | "output_levels" | "profile_switched" | "settings_changed" | "virtual_function" | "visual_colors_changed";
}

export interface WsHistoryChangedEvent extends WsEvent {
    canRedo: boolean;
    canUndo: boolean;
    type: "history_changed";
}

export interface WsIntegrationStatusEvent extends WsEvent {
    connected: { [index: string]: boolean };
    type: "integration_status";
}

export interface WsKnobEvent extends WsEvent {
    knob: number;
    serial: string;
    ticks?: number;
    type: "knob_rotate";
    value: number;
}

export interface WsLightingChangedEvent extends WsEvent {
    dialColors: string[];
    lightingConfig: LightingConfig;
    logoColor: string;
    serial: string;
    sliderColors: string[][];
    sliderLabelColors: string[];
    type: "lighting_changed";
}

export interface WsNewVersionAvailableEvent extends WsEvent {
    type: "new_version_available";
    url: string;
    version: string;
}

export interface WsOutputChangedEvent extends WsEvent {
    index: number;
    output?: OutputSetting;
    profile: string;
    serial: string;
    type: "output_changed";
}

export interface WsOutputFollowingEvent extends WsEvent {
    outputs: number[];
    serial: string;
    type: "output_following";
}

export interface WsOutputLevelsEvent extends WsEvent {
    faces: { [index: string]: ControlFace };
    levels: { [index: string]: number };
    lights: { [index: string]: string };
    serial: string;
    texts: { [index: string]: ShownText };
    type: "output_levels";
}

export interface WsProfileSwitchedEvent extends WsEvent {
    activeBank?: string;
    baseLayerSnapshot?: ProfileSnapshotDto;
    dialColors: string[];
    lightingConfig: LightingConfig;
    logoColor: string;
    profileName: string;
    profileSnapshot: ProfileSnapshotDto;
    serial: string;
    sliderColors: string[][];
    sliderLabelColors: string[];
    type: "profile_switched";
}

export interface WsSettingsChangedEvent extends WsEvent {
    type: "settings_changed";
}

export interface WsVirtualFunctionEvent extends WsEvent {
    function: string;
    serial: string;
    type: "virtual_function";
}

export interface WsVisualColorsChangedEvent extends WsEvent {
    dialColors: string[];
    logoColor: string;
    serial: string;
    sliderColors: string[][];
    sliderLabelColors: string[];
    type: "visual_colors_changed";
}

export type AlertEffect = "STEADY" | "BLINK" | "PULSE" | "OFF";

export type AlertTrigger = "TASKBAR_FLASH" | "MIC_IN_USE" | "NOTIFICATION" | "WINDOW_TITLE" | "CONDITION" | "MUTED";

export type AnalogKind = "KNOB" | "SLIDER" | "ENCODER";

export type BrightnessSource = "DIAL" | "BUTTON";

export type ButtonControlMode = "ENABLE" | "DISABLE" | "TOGGLE" | "STRING";

export type ButtonType = "MONO" | "MUTE" | "SOLO" | "MC" | "EQ" | "A1" | "A2" | "A3" | "A4" | "A5" | "B1" | "B2" | "B3" | "SEL" | "MIXA" | "MIXB" | "REPEAT" | "COMPOSITE";

export type By = "action" | "pressed" | "bank" | "name" | "time" | "baseLayer" | "nothing";

export type ChooseAppMode = "replace" | "add";

export type CommandsType = "allAtOnce" | "sequential";

export type ControlType = "STRIP" | "BUS";

export type CurveMode = "amount" | "points";

export type DeviceType = "PCPANEL_RGB" | "PCPANEL_MINI" | "PCPANEL_PRO";

export type DialControlMode = "NEG_12_TO_12" | "ZERO_TO_10" | "NEG_40_TO_12" | "NEG_60_TO_12" | "NEG_INF_TO_12" | "NEG_INF_TO_ZERO";

export type DialType = "GAIN" | "AUDIBILITY" | "COMP" | "GATE" | "LIMIT" | "EQGAIN1" | "EQGAIN2" | "EQGAIN3" | "REVERB" | "DELAY" | "FX1" | "FX2" | "RETURNREVERB" | "RETURNDELAY" | "RETURNFX1" | "RETURNFX2";

export type DiscoveryMode = "AUTO" | "MANUAL";

export type FocusAppMode = "replace" | "toggle" | "add" | "remove";

export type Gesture = "press" | "release" | "grab" | "letGo" | "move" | "turn" | "hold";

export type InputType = "cc" | "cc14" | "pitchBend" | "note" | "ccButton" | "programChange";

export type KeystrokeType = "KEY" | "TEXT";

export type Kind = "connect" | "change" | "run";

export type Kinds = "dial" | "button" | "dblbutton" | "releasebutton" | "holdbutton";

export type LevelSource = "actions" | "none" | "value";

export type LightColorModel = "NONE" | "MONOCHROME" | "RGB" | "SCALAR_0_254";

export type LightGroupKind = "DIAL" | "SLIDER" | "SLIDER_LABEL" | "LOGO" | "GENERIC";

export type LightingMode = "ALL_COLOR" | "ALL_RAINBOW" | "ALL_WAVE" | "ALL_BREATH" | "SINGLE_COLOR" | "CUSTOM";

export type LightsMode = "ALL" | "UNASSIGNED" | "PICKED";

export type Mode = "SCREEN" | "PROCESS" | "FOCUS";

export type MuteType = "mute" | "unmute" | "toggle";

export type ObsActionType = "START_STREAM" | "STOP_STREAM" | "TOGGLE_STREAM" | "START_RECORD" | "STOP_RECORD" | "TOGGLE_RECORD" | "TOGGLE_RECORD_PAUSE" | "PAUSE_RECORD" | "RESUME_RECORD" | "START_VIRTUAL_CAM" | "STOP_VIRTUAL_CAM" | "TOGGLE_VIRTUAL_CAM" | "START_REPLAY_BUFFER" | "STOP_REPLAY_BUFFER" | "TOGGLE_REPLAY_BUFFER" | "SAVE_REPLAY_BUFFER";

export type Outcome = "allowed" | "canceled" | "failed";

export type Output = "light" | "level" | "text";

export type OverlayPosition = "topLeft" | "topMiddle" | "topRight" | "middleLeft" | "middleMiddle" | "middleRight" | "bottomLeft" | "bottomMiddle" | "bottomRight";

export type OverlayTheme = "PCPANEL" | "LIGHT" | "DARK";

export type Place = "mouse" | "middle" | "last";

export type RelativeEncoding = "signMagnitude" | "twosComplement" | "binaryOffset";

export type ShortcutStatus = "ACTIVE" | "INCOMPLETE" | "NEEDS_KEY" | "DUPLICATE" | "TAKEN" | "NOT_ALLOWED" | "NO_KEY" | "UNAVAILABLE";

export type SINGLE_KNOB_MODE = "NONE" | "STATIC" | "VOLUME_GRADIENT" | "AUDIO_LEVEL" | "SENSOR";

export type SINGLE_LOGO_MODE = "NONE" | "STATIC" | "RAINBOW" | "BREATH" | "AUDIO_LEVEL" | "SENSOR";

export type SINGLE_SLIDER_LABEL_MODE = "NONE" | "STATIC" | "SENSOR";

export type SINGLE_SLIDER_MODE = "NONE" | "STATIC" | "STATIC_GRADIENT" | "VOLUME_GRADIENT" | "AUDIO_LEVEL" | "SENSOR";

export type SonarChannel = "Game" | "Chat" | "Mic" | "Media" | "Aux" | "Master";

export type SonarMixSelection = "monitoring" | "streaming" | "both";

export type SourceKind = "OUTPUT" | "INPUT" | "APP" | "ANY_APP";

export type StreamDeckState = "disabled" | "notInstalled" | "notRunning" | "deckOff" | "unavailable" | "ready";

export type UiTheme = "SYSTEM" | "LIGHT" | "DARK";

export type VisualizerStyle = "RAINBOW" | "TWO_COLORS" | "PULSE";

export type VisualizerWhen = "OFF" | "PLAYING" | "ALWAYS";

export type VolumeButton = "mute" | "next" | "prev" | "stop" | "playPause";

export type WaveLinkCommandTarget = "Input" | "Channel" | "Mix" | "Output" | "MixMaster";

export type WsEventUnion = WsAssignmentChangedEvent | WsBanksChangedEvent | WsBrightnessOwnerEvent | WsOutputChangedEvent | WsOutputLevelsEvent | WsOutputFollowingEvent | WsBankChangedEvent | WsButtonEvent | WsDeviceConnectedEvent | WsDeviceDisconnectedEvent | WsDeviceRemovedEvent | WsDeviceOrderEvent | WsDeviceRenamedEvent | WsKnobEvent | WsControlPositionEvent | WsVirtualFunctionEvent | WsLightingChangedEvent | WsProfileSwitchedEvent | WsVisualColorsChangedEvent | DeviceSnapshotDto | WsControlSettingChangedEvent | WsNewVersionAvailableEvent | WsHistoryChangedEvent | WsAlertsLitEvent | WsIntegrationStatusEvent | WsAgentRequestsEvent | WsSettingsChangedEvent;
