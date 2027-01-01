package com.getpcpanel.device.feedback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.getpcpanel.alerts.AlertService;
import com.getpcpanel.alerts.NotificationVars;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.commands.SoftTakeover;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.ButtonAction;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.commands.command.LevelReadable;
import com.getpcpanel.commands.command.StateReadable;
import com.getpcpanel.commands.curve.CurveService;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.LightState;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.integration.streamdeck.StreamDeckMuteResolver;
import com.getpcpanel.integration.streamdeck.StreamDeckStates;
import com.getpcpanel.integration.streamdeck.command.CommandStreamDeckAction;
import com.getpcpanel.integration.volume.command.CommandVolumeProcessMute;
import com.getpcpanel.integration.volume.mutecolor.MuteStateResolver;
import com.getpcpanel.integration.volume.platform.MuteType;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.profile.dto.VisualizerConfig.LightsMode;
import com.getpcpanel.sleepdetection.PanelsDarkEvent;
import com.getpcpanel.rest.model.dto.OutputDefaultDto;
import com.getpcpanel.template.TemplateScope;

class FeedbackServiceTest {
    private static final String SERIAL = "midi:x";
    private static final int FADER = 0;
    private static final int PLAY = 1;
    private static final int STRIP = 2;
    private static final int TIME = 3;
    private static final int ASSIGN = 4;
    private static final int RING = 5;
    private static final int JOG = 6;
    private static final int METER = 7;

    private FakeOutputs outputs;
    private Profile profile;
    private TestService service;
    private final List<MuteStateResolver> resolvers = new ArrayList<>();
    private final List<FollowingOutputsChangedEvent> followingEvents = new ArrayList<>();
    private AlertService lists;
    private SoftTakeover takeover;

    @BeforeEach
    void setUp() {
        outputs = new FakeOutputs();
        profile = new Profile("p", () -> LightingConfig.createAllColor("#000000"));
        resolvers.clear();
        followingEvents.clear();
        takeover = Mockito.mock(SoftTakeover.class);
        service = new TestService();
        lists = Mockito.mock(AlertService.class);
        @SuppressWarnings("unchecked") jakarta.enterprise.inject.Instance<AlertService> instance = Mockito.mock(jakarta.enterprise.inject.Instance.class);
        Mockito.when(instance.isResolvable()).thenReturn(true);
        Mockito.when(instance.get()).thenReturn(lists);
        service.alerts = instance;
    }

    /** Gives a control a list whose {@code line} counts now; null when none does. */
    private void shows(int index, @Nullable NotificationAlert line) {
        Mockito.when(lists.hasList(SERIAL, index)).thenReturn(true);
        Mockito.when(lists.hasConditions(SERIAL, index)).thenReturn(true);
        Mockito.when(lists.showingOn(SERIAL, index))
               .thenReturn(Optional.ofNullable(line).map(l -> new AlertService.Showing(l, NotificationVars.NONE, l.effectOrDefault())));
    }

    private static NotificationAlert condition(AlertEffect effect) {
        return NotificationAlert.builder().trigger(AlertTrigger.CONDITION).condition("media.playing").effect(effect).build();
    }

    @Test
    void explainsWhatALightShowsAndWhy() {
        var held = service.explain(SERIAL, profile, PLAY).getFirst();
        assertEquals("off", held.now());
        assertTrue(held.why().contains("held"));

        shows(PLAY, condition(AlertEffect.STEADY));

        var on = service.explain(SERIAL, profile, PLAY).getFirst();
        assertEquals("on", on.now());
        assertTrue(on.why().contains("media.playing"), on.why());
    }

    @Test
    void explainsATextAndLeavesOutWhatTheDeviceDoesNotShow() {
        service.rendered = "Hi";
        var text = service.explain(SERIAL, profile, STRIP).getFirst();
        assertEquals("Hi", text.now());
        assertEquals("its default text", text.why());
        assertEquals(List.of(), service.explain(SERIAL, profile, JOG));
    }

    private OutputDefaultDto emptyOutput(OutputDefaultDto.Output output, int index) {
        return service.defaults(SERIAL, profile, index).stream().filter(d -> d.output() == output).findFirst().orElseThrow();
    }

    @Test
    void tellsWhatDecidesAnEmptyLight() {
        assertEquals(OutputDefaultDto.By.pressed, emptyOutput(OutputDefaultDto.Output.light, PLAY).by());

        var state = new StateCommand(true);
        profile.setButtonData(PLAY, commands(new StateCommand(null), state));
        var followed = emptyOutput(OutputDefaultDto.Output.light, PLAY);
        assertEquals(OutputDefaultDto.By.action, followed.by());
        assertEquals(state, followed.action());
        assertEquals("on", followed.now());
    }

    @Test
    void aMuteActionDecidesItsLightWhileItsAppIsNotRunning() {
        var mute = new CommandVolumeProcessMute(Set.of("spotify"), MuteType.toggle);
        profile.setButtonData(PLAY, commands(mute));

        var followed = emptyOutput(OutputDefaultDto.Output.light, PLAY);
        assertEquals(OutputDefaultDto.By.action, followed.by());
        assertEquals(mute, followed.action());
        assertNull(followed.now());
    }

    @Test
    void tellsWhatDecidesAnEmptyLevel() {
        assertEquals(OutputDefaultDto.By.nothing, emptyOutput(OutputDefaultDto.Output.level, FADER).by());

        profile.setDialData(FADER, commands(new LevelCommand(1f)));
        assertEquals("100%", emptyOutput(OutputDefaultDto.Output.level, FADER).now());

        profile.setDialData(FADER, commands(new LevelCommand(null)));
        var unknown = emptyOutput(OutputDefaultDto.Output.level, FADER);
        assertEquals(OutputDefaultDto.By.action, unknown.by());
        assertNull(unknown.now());
    }

    @Test
    void tellsWhatDecidesAnEmptyText() {
        assertEquals(OutputDefaultDto.By.name, emptyOutput(OutputDefaultDto.Output.text, STRIP).by());

        profile.setDialData(FADER, commands(new NamingCommand("Alice")));
        var named = emptyOutput(OutputDefaultDto.Output.text, STRIP);
        assertEquals(OutputDefaultDto.By.action, named.by());
        assertEquals("Alice", named.now());
    }

    private final class TestService extends FeedbackService {
        String rendered = "";
        TemplateScope lastScope;

        TestService() {
            baseLayer = new BaseLayerService();
            curves = new CurveService() {
                @Override
                public com.getpcpanel.commands.curve.Curve forControl(@Nullable com.getpcpanel.profile.dto.KnobSetting setting) {
                    return com.getpcpanel.commands.curve.Curves.resolve(null, List.of());
                }
            };
            muteResolvers = resolvers;
            takeover = FeedbackServiceTest.this.takeover;
            runner = Runnable::run;
            followingChanged = followingEvents::add;
        }

        List<FeedbackOutputs> present;

        @Override protected List<FeedbackOutputs> outputDevices() { return present == null ? List.of(outputs) : present; }
        @Override protected Optional<Profile> profileOf(String serial) { return Optional.of(profile); }
        @Override protected com.getpcpanel.template.TemplateResult preview(String template, TemplateScope scope) {
            return new com.getpcpanel.template.TemplateResult(rendered, List.of("{{ nope }}"), null);
        }
        @Override protected String render(String template, TemplateScope scope) {
            lastScope = scope;
            return rendered.isEmpty() ? template : rendered;
        }
    }

    @Test
    void aDisplayRendersForTheFaderItBelongsWith() {
        assertEquals(FADER, service.displayControl(SERIAL, STRIP));
        assertEquals(PLAY, service.displayControl(SERIAL, PLAY), "a light renders for itself");
        assertEquals(STRIP, service.displayControl("other", STRIP), "a device without feedback renders for the control itself");
    }

    @Test
    void tickingStopsOnceNoDeviceShowsAnything() {
        service.startTicking();
        assertTrue(service.isTicking());

        service.present = List.of();
        for (var i = 0; i < FeedbackService.IDLE_TICKS; i++) {
            service.tick();
        }

        assertFalse(service.isTicking());
        service.present = null;
        service.startTicking();
        assertTrue(service.isTicking(), "a device that connects again starts it again");
        service.onShutdown(null);
    }

    @Test
    void faderFollowsTheLevelOfItsDialAction() {
        profile.setDialData(FADER, commands(new LevelCommand(0.5f)));

        service.refresh();

        assertEquals(127, outputs.levels.get(FADER), "half way on a linear control (127.5, the nearer position below)");
    }

    @Test
    void aFaderSetToGoesTo0WhileMutedAndBackToTheLevel() {
        profile.setDialData(FADER, commands(new LevelCommand(1f)));
        var muted = new boolean[] { true };
        resolvers.add((cmds, target) -> Optional.of(muted[0]));
        service.refresh();
        assertEquals(255, outputs.levels.get(FADER), "without the switch a mute changes nothing");
        outputs.levels.clear();

        var setting = new OutputSetting();
        setting.setZeroWhenMuted(true);
        profile.getOutputData().put(FADER, setting);
        service.refresh();
        assertEquals(0, outputs.shownLevels.get(FADER));
        assertTrue(outputs.levels.isEmpty());
        Mockito.verify(takeover).putAtZero(SERIAL, FADER);
        assertEquals("0%", service.explain(SERIAL, profile, FADER).getFirst().now());

        outputs.heldAt = 90;
        service.refresh();
        Mockito.verify(takeover).putAtZero(SERIAL, FADER); // a hand is on its way up: it goes on from where it was

        muted[0] = false;
        Mockito.clearInvocations(takeover);
        service.refresh();
        assertEquals(255, outputs.levels.get(FADER));
        Mockito.verify(takeover, Mockito.never()).backAtLevel(SERIAL, FADER); // the hand still holds it below

        outputs.heldAt = null;
        outputs.shownLevels.clear();
        service.refresh();
        Mockito.verify(takeover).backAtLevel(SERIAL, FADER);
    }

    @Test
    void unknownLevelLeavesTheFaderAlone() {
        profile.setDialData(FADER, commands(new LevelCommand(null)));

        service.refresh();

        assertTrue(outputs.levels.isEmpty());
    }

    @Test
    void lightFollowsTheButtonActionState() {
        profile.setButtonData(PLAY, commands(new StateCommand(true)));

        service.refresh();

        assertEquals(LightState.on, outputs.lights.get(PLAY));
    }

    @Test
    void lightFollowsMuteState() {
        profile.setButtonData(PLAY, commands(new StateCommand(null)));
        resolvers.add((cmds, target) -> Optional.of(true));

        service.refresh();

        assertEquals(LightState.on, outputs.lights.get(PLAY));
    }

    @Test
    void lightFollowsAStreamDeckAction() {
        var states = Mockito.mock(StreamDeckStates.class);
        resolvers.add(new StreamDeckMuteResolver(states));
        profile.setButtonData(PLAY, commands(new CommandStreamDeckAction("mute", "Toggle Mute")));

        Mockito.when(states.stateOf("mute")).thenReturn(Optional.of(1));
        service.refresh();
        assertEquals(LightState.on, outputs.lights.get(PLAY));

        Mockito.when(states.stateOf("mute")).thenReturn(Optional.of(0));
        service.refresh();
        assertEquals(LightState.off, outputs.lights.get(PLAY));
    }

    @Test
    void lightIsOnWhilePressed() {
        service.onButton(new ButtonPressEvent(SERIAL, PLAY, true));
        assertEquals(LightState.on, outputs.lights.get(PLAY));

        service.onButton(new ButtonPressEvent(SERIAL, PLAY, false));
        assertEquals(LightState.off, outputs.lights.get(PLAY));
    }

    @Test
    void whatIsOnAButtonFollowsTheLineThatCountsAndElseItsSetting() {
        service.refresh();
        assertNull(outputs.faces.get(PLAY), "as its template has it");

        var setting = new OutputSetting();
        setting.setText("Mute\n{{ x }}");
        profile.getOutputData().put(PLAY, setting);
        service.refresh();
        assertEquals(new ControlFace(null, "Mute {{ x }}"), outputs.faces.get(PLAY), "one line");

        setting.setIcon("volume");
        service.refresh();
        assertEquals(new ControlFace("volume", null), outputs.faces.get(PLAY));

        shows(PLAY, condition(AlertEffect.STEADY));
        service.refresh();
        assertEquals(new ControlFace("volume", null), outputs.faces.get(PLAY), "a line without one leaves it");

        shows(PLAY, condition(AlertEffect.STEADY).toBuilder().icon("volume-x").build());
        service.refresh();
        assertEquals(new ControlFace("volume-x", null), outputs.faces.get(PLAY));
        assertEquals(LightState.on, outputs.lights.get(PLAY));
        assertEquals("icon volume-x", service.explain(SERIAL, profile, PLAY).getLast().now());

        shows(PLAY, condition(AlertEffect.STEADY).toBuilder().text("Muted").build());
        service.refresh();
        assertEquals(new ControlFace(null, "Muted"), outputs.faces.get(PLAY));
    }

    @Test
    void theLineThatCountsDecidesTheLight() {
        profile.setButtonData(PLAY, commands(new StateCommand(true)));
        shows(PLAY, condition(AlertEffect.BLINK));
        service.refresh();
        assertEquals(LightState.blink, outputs.lights.get(PLAY));

        shows(PLAY, condition(AlertEffect.OFF));
        service.refresh();
        assertEquals(LightState.off, outputs.lights.get(PLAY), "a condition can turn it off");
    }

    @Test
    void aLightCanBeOffWhileMutedAndOnOtherwise() {
        profile.setButtonData(PLAY, commands(new StateCommand(true)));
        profile.getOutputData().put(PLAY, new OutputSetting(null, "on"));
        shows(PLAY, NotificationAlert.builder().trigger(AlertTrigger.MUTED).effect(AlertEffect.OFF).build());
        service.refresh();
        assertEquals(LightState.off, outputs.lights.get(PLAY));

        shows(PLAY, null);
        service.refresh();
        assertEquals(LightState.on, outputs.lights.get(PLAY));
    }

    @Test
    void aLightThatFollowsItsActionCanOtherwiseBeOnWhilePressed() {
        profile.setButtonData(PLAY, commands(new StateCommand(false)));
        profile.getOutputData().put(PLAY, new OutputSetting(null, "pressed"));
        service.onButton(new ButtonPressEvent(SERIAL, PLAY, true));
        assertEquals(LightState.on, outputs.lights.get(PLAY));
        service.onButton(new ButtonPressEvent(SERIAL, PLAY, false));
        assertEquals(LightState.off, outputs.lights.get(PLAY));

        profile.setButtonData(PLAY, commands(new StateCommand(true)));
        service.refresh();
        assertEquals(LightState.on, outputs.lights.get(PLAY), "its action's state still counts");
    }

    @Test
    void withoutALineThatCountsALightIsAsSetOtherwise() {
        profile.setButtonData(PLAY, commands(new StateCommand(true)));
        shows(PLAY, null);
        service.refresh();
        assertEquals(LightState.off, outputs.lights.get(PLAY), "the list holds its action's state");

        profile.getOutputData().put(PLAY, new OutputSetting(null, "blink"));
        service.refresh();
        assertEquals(LightState.blink, outputs.lights.get(PLAY));
    }

    @Test
    void aRingShowsTheLevelOfTheLineThatCounts() {
        profile.setDialData(RING, commands(new LevelCommand(0.5f)));
        shows(RING, NotificationAlert.builder().trigger(AlertTrigger.CONDITION).condition("obs.streaming").level("100").build());
        service.refresh();
        assertEquals(255, outputs.shownLevels.get(RING));
    }

    @Test
    void aLightWithAListKeepsUpdatingWhenItsActionFollowsFocus() {
        profile.setButtonData(PLAY, commands(new FocusStateCommand()));
        shows(PLAY, condition(AlertEffect.STEADY));

        service.tick();

        assertEquals(LightState.on, outputs.lights.get(PLAY));
    }

    @Test
    void aShortSegmentDisplayIsBlankUntilItIsGivenAText() {
        profile.getBanks().put(FADER, new com.getpcpanel.profile.dto.ControlBanks("Focus", java.util.List.of(new com.getpcpanel.profile.dto.Bank("d", "Discord", null, null))));
        service.refresh();
        assertEquals("", outputs.texts.get(ASSIGN));

        profile.getOutputData().put(ASSIGN, new OutputSetting("{{ bank.name }}", null));
        service.refresh();
        assertEquals("{{ bank.name }}", outputs.texts.get(ASSIGN));
    }

    @Test
    void aFaderSetToMoveWithNothingStaysWhereItIs() {
        profile.setDialData(FADER, commands(new LevelCommand(0.5f)));
        var setting = new OutputSetting();
        setting.setLevel(OutputSetting.LevelSource.none);
        profile.getOutputData().put(FADER, setting);

        service.refresh();

        assertTrue(outputs.levels.isEmpty());
        assertTrue(outputs.shownLevels.isEmpty());
    }

    @Test
    void aMeterCanShowAValue() {
        var setting = new OutputSetting();
        setting.setLevel(OutputSetting.LevelSource.value);
        setting.setLevelValue("{{ 25 }}");
        profile.getOutputData().put(METER, setting);
        service.rendered = "25";

        service.refresh();

        assertEquals(64, outputs.meters.get(METER), "25 of 100");
    }

    @Test
    void aMeterValueThatIsNoNumberShowsNothing() {
        var setting = new OutputSetting();
        setting.setLevel(OutputSetting.LevelSource.value);
        setting.setLevelValue("{{ name }}");
        profile.getOutputData().put(METER, setting);
        service.rendered = "Fader";

        service.refresh();

        assertEquals(0, outputs.meters.get(METER));
    }

    @Test
    void aMeterShowingItsAudioSourceIsLeftToTheAudioMeters() {
        service.refresh();

        assertTrue(outputs.meters.isEmpty());
    }

    @Test
    void aLevelCanShowAValueOfItsOwn() {
        profile.setDialData(FADER, commands(new LevelCommand(0.5f)));
        var setting = new OutputSetting();
        setting.setLevel(OutputSetting.LevelSource.value);
        setting.setLevelValue("{{ 25 }}");
        profile.getOutputData().put(FADER, setting);
        service.rendered = "25";

        service.refresh();

        assertEquals(64, outputs.shownLevels.get(FADER), "25 of 100");
        assertEquals(127, outputs.seeds.get(FADER), "what the control turns from is still its actions' level");
        assertTrue(outputs.levels.isEmpty(), "only the value shows");
    }

    @Test
    void displayShowsItsTextTemplate() {
        profile.getOutputData().put(STRIP, new OutputSetting("Hello", null));

        service.refresh();

        assertEquals("Hello", outputs.texts.get(STRIP));
    }

    @Test
    void displayDefaultsToTheNameOfTheFadersAction() {
        profile.setDialData(FADER, commands(new LevelCommand(0.5f)));

        service.refresh();

        assertEquals("{{ name }}", outputs.texts.get(STRIP));
        assertEquals(FADER, service.lastScope.control());
        assertEquals(1, service.lastScope.commands().getCommands().size());
    }

    @Test
    void displayDefaultsToWhatTheActionNames() {
        profile.setDialData(FADER, commands(new NamingCommand("Alice")));

        service.refresh();

        assertEquals("Alice", outputs.texts.get(STRIP));
    }

    @Test
    void displayShowsTheBankAndWhatItsActionNames() {
        service.baseLayer.banks = new com.getpcpanel.profile.BankService();
        profile.setDialData(FADER, commands(new LevelCommand(0.5f)));
        var bank = new com.getpcpanel.profile.dto.Bank("b2", "Chat", commands(new NamingCommand("Alice")), null);
        profile.getBanks().put(FADER, new com.getpcpanel.profile.dto.ControlBanks("Game", List.of(bank)));
        service.baseLayer.banks.setActive(outputs.serial(), profile.getName(), "Chat");

        service.refresh();

        assertEquals("Chat\nAlice", outputs.texts.get(STRIP));
    }

    @Test
    void segmentDisplayDefaultsToTheTime() {
        service.refresh();

        assertTrue(outputs.texts.get(TIME).matches("\\d{2}:\\d{2}:\\d{2}"), outputs.texts.get(TIME));
    }

    @Test
    void darkBlanksAndWakeRestores() {
        profile.getOutputData().put(STRIP, new OutputSetting("Hello", null));
        service.refresh();

        service.onPanelsDark(new PanelsDarkEvent(true, true));
        assertEquals(1, outputs.blanks);
        outputs.texts.clear();
        service.refresh();
        assertTrue(outputs.texts.isEmpty(), "nothing is written while dark");

        service.onPanelsDark(new PanelsDarkEvent(false, true));
        assertEquals("Hello", outputs.texts.get(STRIP));
    }

    @Test
    void darkBeforeTheFeedbackThreadRunsIsKept() {
        service.runner = work -> { }; // no device yet: nothing runs
        service.onPanelsDark(new PanelsDarkEvent(true, true));
        service.runner = Runnable::run;
        profile.getOutputData().put(STRIP, new OutputSetting("Hello", null));

        service.refresh();

        assertTrue(outputs.texts.isEmpty(), "a device that appears while dark stays dark");
    }

    @Test
    void shutdownBlanks() {
        service.onShutdown(null);

        assertEquals(1, outputs.blanks);
        service.refresh();
        assertTrue(outputs.texts.isEmpty());
    }

    @Test
    void eventsOnlyQueueWorkForTheFeedbackThread() {
        var queued = new ArrayList<Runnable>();
        service.runner = queued::add;

        service.onButton(new ButtonPressEvent(SERIAL, PLAY, true));
        assertTrue(outputs.lights.isEmpty(), "the event thread writes nothing to the device");

        queued.forEach(Runnable::run);
        assertEquals(LightState.on, outputs.lights.get(PLAY));
    }

    @Test
    void theTickLeavesFocusTargetsToFocusChanges() {
        profile.setDialData(FADER, commands(new FocusLevelCommand(0.5f)));

        service.tick();
        assertTrue(outputs.levels.isEmpty());

        service.onFocusChanged(new com.getpcpanel.profile.WindowFocusChangedEvent("app.exe"));
        assertEquals(127, outputs.levels.get(FADER));
    }

    private java.util.Set<Integer> following() {
        service.refresh();
        return followingEvents.isEmpty() ? java.util.Set.of() : followingEvents.getLast().outputs();
    }

    @Test
    void lightsThatFollowAConditionOrTheirActionsStateAreReported() {
        assertEquals(java.util.Set.of(METER), following(), "a light lit only while held follows nothing; a meter shows its source");

        profile.setButtonData(PLAY, commands(new StateCommand(false)));
        assertEquals(java.util.Set.of(PLAY, METER), following(), "its action's state, on or off");

        profile.setNotifications(java.util.Map.of("control:" + PLAY, List.of(NotificationAlert.muted("#FF0000", null, true, "m"))));
        profile.getOutputData().put(PLAY, new OutputSetting(null, "on"));
        assertEquals(java.util.Set.of(METER), following(), "fixed on, and not following its action");

        shows(PLAY, null);
        assertEquals(java.util.Set.of(PLAY, METER), following());
    }

    @Test
    void aRingFollowsTheLevelItShows() {
        profile.setDialData(RING, commands(new LevelCommand(0.5f)));
        assertEquals(java.util.Set.of(RING, METER), following());

        var none = new OutputSetting();
        none.setLevel(OutputSetting.LevelSource.none);
        profile.getOutputData().put(RING, none);
        assertEquals(java.util.Set.of(METER), following(), "a ring set to show nothing");

        var value = new OutputSetting();
        value.setLevel(OutputSetting.LevelSource.value);
        value.setLevelValue("50");
        profile.getOutputData().put(RING, value);
        assertEquals(java.util.Set.of(RING, METER), following());
    }

    @Test
    void whichOutputsFollowSomethingIsReportedOnlyWhenItChanges() {
        profile.setButtonData(PLAY, commands(new StateCommand(true)));
        service.refresh();
        service.refresh();
        service.tick();

        assertEquals(1, followingEvents.size());
    }

    private List<Integer> visualized(LightsMode mode, String... picked) {
        return service.visualizerOutputs(SERIAL, mode, java.util.Set.of(picked)).stream().map(FeedbackOutputs.Output::index).sorted().toList();
    }

    @Test
    void allIsEveryLightRingAndMeterWhateverTheyShow() {
        profile.setButtonData(PLAY, commands(new StateCommand(true)));
        profile.setDialData(RING, commands(new LevelCommand(0.5f)));

        assertEquals(List.of(PLAY, RING, METER), visualized(LightsMode.ALL), "never a fader, a display, or a wheel without a ring");
    }

    @Test
    void unassignedIsWhatFollowsNothing() {
        assertEquals(List.of(PLAY, RING), visualized(LightsMode.UNASSIGNED), "a meter always shows its source");

        profile.setButtonData(PLAY, commands(new StateCommand(true)));
        assertEquals(List.of(RING), visualized(LightsMode.UNASSIGNED));

        profile.setButtonData(PLAY, commands(new StateCommand(null)));
        assertEquals(List.of(PLAY, RING), visualized(LightsMode.UNASSIGNED), "an action that knows no state shows nothing");

        profile.setDialData(RING, commands(new LevelCommand(0.5f)));
        assertEquals(List.of(PLAY), visualized(LightsMode.UNASSIGNED));
    }

    @Test
    void pickedIsWhatWasPickedWhateverItShows() {
        profile.setButtonData(PLAY, commands(new StateCommand(true)));

        assertEquals(List.of(PLAY, METER), visualized(LightsMode.PICKED, "control:" + PLAY, "control:" + METER, "control:" + STRIP));
        assertEquals(List.of(), visualized(LightsMode.PICKED));
    }

    @Test
    void theVisualizerUsesNothingOnADeviceWithoutOutputs() {
        assertEquals(List.of(), service.visualizerOutputs("other", LightsMode.ALL, java.util.Set.of()));
    }

    // ── fakes ──────────────────────────────────────────────────────────────

    private static Commands commands(Command... list) {
        return new Commands(List.of(list), CommandsType.allAtOnce);
    }

    private static final class FakeOutputs implements FeedbackOutputs {
        final Map<Integer, Integer> levels = new java.util.HashMap<>();
        final Map<Integer, LightState> lights = new java.util.HashMap<>();
        final Map<Integer, String> texts = new java.util.HashMap<>();
        int blanks;

        @Override public String serial() { return SERIAL; }

        @Override
        public List<Output> outputs() {
            return List.of(new Output(FADER, "fader", ControlKind.fader, Kind.level),
                    new Output(PLAY, "play", ControlKind.button, Kind.light),
                    new Output(PLAY, "play", ControlKind.button, Kind.face),
                    new Output(STRIP, "strip", ControlKind.display, Kind.text),
                    new Output(TIME, "time", ControlKind.segmentDisplay, Kind.text),
                    new Output(ASSIGN, "assign", ControlKind.segmentDisplay, Kind.text, 2),
                    new Output(RING, "ring", ControlKind.encoder, Kind.level),
                    new Output(JOG, "jog", ControlKind.wheel, Kind.level, 0, null, false),
                    new Output(METER, "meter", ControlKind.meter, Kind.meter));
        }

        @Override public void writeLevel(int index, int value) { levels.put(index, value); }
        /** Where a hand holds the fader, which then takes nothing. */
        @Nullable Integer heldAt;
        @Override public Object shown(int index, Kind kind) { return heldAt != null ? heldAt : shownLevels.getOrDefault(index, levels.get(index)); }
        final Map<Integer, Integer> shownLevels = new java.util.HashMap<>();
        @Override public void showLevel(int index, int value) { shownLevels.put(index, value); }
        final Map<Integer, Integer> meters = new java.util.HashMap<>();
        @Override public void showMeter(int index, int value) { meters.put(index, value); }
        final Map<Integer, Integer> seeds = new java.util.HashMap<>();
        @Override public void seedLevel(int index, int value) { seeds.put(index, value); }
        @Override public void writeLight(int index, LightState state) { lights.put(index, state); }
        @Override public void writeText(int index, String text) { texts.put(index, text); }
        final Map<Integer, ControlFace> faces = new java.util.HashMap<>();
        @Override public void writeFace(int index, @Nullable ControlFace face) { faces.put(index, face); }
        @Override public void blank() { blanks++; }
    }

    private static final class LevelCommand extends Command implements DialAction, LevelReadable {
        @Nullable private final Float level;

        LevelCommand(@Nullable Float level) {
            this.level = level;
        }

        @Override public String buildLabel() { return "Level"; }
        @Override public void execute(DialActionParameters context) { }
        @Nullable @Override public DialCommandParams getDialParams() { return null; }
        @Nullable @Override public Float readLevel() { return level; }
    }

    private static final class NamingCommand extends Command implements DialAction, com.getpcpanel.commands.command.DisplayText {
        private final String name;

        NamingCommand(String name) {
            this.name = name;
        }

        @Override public String buildLabel() { return "Naming"; }
        @Override public void execute(DialActionParameters context) { }
        @Nullable @Override public DialCommandParams getDialParams() { return null; }
        @Override public String displayText(String serial, int control) { return name; }
    }

    private static final class FocusLevelCommand extends Command implements DialAction, LevelReadable, com.getpcpanel.commands.command.FocusDependent {
        private final float level;

        FocusLevelCommand(float level) {
            this.level = level;
        }

        @Override public String buildLabel() { return "Focus"; }
        @Override public void execute(DialActionParameters context) { }
        @Nullable @Override public DialCommandParams getDialParams() { return null; }
        @Override public Float readLevel() { return level; }
    }

    private static final class FocusStateCommand extends Command implements ButtonAction, com.getpcpanel.commands.command.FocusDependent {
        @Override public String buildLabel() { return "Focus"; }
        @Override public void execute() { }
    }

    private static final class StateCommand extends Command implements ButtonAction, StateReadable {
        @Nullable private final Boolean state;

        StateCommand(@Nullable Boolean state) {
            this.state = state;
        }

        @Override public String buildLabel() { return "State"; }
        @Override public void execute() { }
        @Nullable @Override public Boolean readState(String serial, int control) { return state; }
    }
}
