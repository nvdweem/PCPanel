package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.Json;
import com.getpcpanel.StubBeans;
import com.getpcpanel.agent.AgentEditor.SlotRef;
import com.getpcpanel.alerts.AlertResource;
import com.getpcpanel.alerts.ConditionStates;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.midi.template.TemplateDescriptorFactory;
import com.getpcpanel.commands.CommandDispatcher;
import com.getpcpanel.commands.CommandModule;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.device.feedback.FeedbackService;
import com.getpcpanel.integration.dialvalue.command.CommandSetDialValue;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.curve.CurveService;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.device.rest.DeviceResource;
import com.getpcpanel.integration.device.BrightnessService;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.profile.BankService;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileBanks;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.template.TemplateInspector;
import com.getpcpanel.template.TemplateResult;
import com.getpcpanel.template.TemplateSaveMigration;
import com.getpcpanel.template.TemplateService;
import com.getpcpanel.profile.dto.CurveDefinition;
import com.getpcpanel.profile.dto.CurveMode;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.rest.EventBroadcaster;
import com.getpcpanel.rest.SettingsResource;
import com.getpcpanel.util.io.FileUtil;
import com.getpcpanel.util.concurrent.Debouncer;
import com.getpcpanel.profile.setup.SetupService;
import com.getpcpanel.profile.setup.dto.SetupPreview;

import jakarta.enterprise.event.Event;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@ResourceLock("cdi")
class AgentEditorTest {
    private static final String AGENT = "Claude";
    private static final ObjectMapper MAPPER = AppLikeMapper.build();
    private static final String VOLUME = "{'_type':'volume.process','processName':['spotify.exe']}";
    private static final String RUN = "{'_type':'program.run','command':'calc'}";

    @TempDir Path tmp;
    private SaveService saves;
    private AgentRequests requests;
    private AgentPlaces places;
    private AgentLighting lighting;
    private DeviceHolder devices;
    private final CommandDispatcher dispatcher = mock(CommandDispatcher.class);
    private final SetupService setups = mock(SetupService.class);
    private AgentEditor sut;

    private AgentDoor door;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        StubBeans.install();
        Event<Object> events = mock(Event.class);
        var files = new FileUtil();
        set(files, "rootPath", tmp.toString());
        var ensure = FileUtil.class.getDeclaredMethod("ensureRoot");
        ensure.setAccessible(true);
        ensure.invoke(files);
        var json = new Json();
        set(json, "mapper", MAPPER);
        saves = new SaveService();
        set(saves, "fileUtil", files);
        set(saves, "json", json);
        set(saves, "devices", new DeviceHolder());
        set(saves, "templateMigration", new TemplateSaveMigration());
        set(saves, "eventBus", events);
        set(saves, "debouncer", new Debouncer());
        set(saves, "originalSaveFile", (Supplier<Object>) () -> null);
        saves.load();
        var descriptor = DescriptorFactory.forType(DeviceType.PCPANEL_PRO);
        saves.get().createSaveForNewDevice("pro", descriptor);
        saves.get().getDeviceSave("pro").setCapabilities(descriptor);
        device().getProfiles().clear();
        device().getProfiles().add(new Profile("Main", DeviceType.PCPANEL_PRO));
        device().getProfiles().add(new Profile("Game", DeviceType.PCPANEL_PRO));
        device().setCurrentProfileName("Main");
        saves.save();
        saves.checkpoint();

        var holder = mock(DeviceHolder.class);
        when(holder.getDevice(any())).thenReturn(java.util.Optional.empty());
        var resource = new DeviceResource();
        set(resource, "bankService", mock(BankService.class));
        set(resource, "broadcaster", mock(EventBroadcaster.class));
        set(resource, "deviceHolder", holder);
        set(resource, "saveService", saves);
        set(resource, "brightnessService", mock(BrightnessService.class));
        set(resource, "eventBus", events);
        places = new AgentPlaces();
        places.saveService = saves;
        places.devices = holder;
        devices = holder;
        lighting = new AgentLighting();
        lighting.mapper = MAPPER;
        var curves = new CurveService();
        set(curves, "saveService", saves);
        requests = new AgentRequests(mock(Event.class));
        sut = new AgentEditor();
        sut.mapper = MAPPER;
        sut.modules = modules();
        sut.places = places;
        door = mock(AgentDoor.class);
        when(door.readsValues()).thenReturn(true);
        when(door.agentId()).thenReturn(AGENT);
        sut.door = door;
        sut.requests = requests;
        sut.dispatcher = dispatcher;
        sut.setups = setups;
        sut.feedback = mock(FeedbackService.class);
        sut.lighting = lighting;
        var alerts = new AlertResource();
        set(alerts, "saveService", saves);
        set(alerts, "broadcaster", mock(EventBroadcaster.class));
        sut.conditions = new AgentConditions();
        sut.conditions.mapper = MAPPER;
        sut.conditions.door = door;
        sut.conditions.alerts = alerts;
        sut.conditions.states = mock(ConditionStates.class);
        sut.conditions.inspector = mock(TemplateInspector.class);
        sut.conditions.templates = mock(TemplateService.class);
        when(sut.conditions.templates.preview(any(), any())).thenReturn(new TemplateResult("true", List.of(), null));
        var settingsResource = new SettingsResource();
        set(settingsResource, "saveService", saves);
        sut.settings = new AgentSettings();
        sut.settings.mapper = MAPPER;
        sut.settings.saveService = saves;
        sut.settings.resource = settingsResource;
        sut.mediaPlayback = List::of;
        sut.silence = new AgentSilence();
        sut.silence.saveService = saves;
        sut.silence.sndCtrl = ISndCtrl.noOp();
        sut.saveService = saves;
        sut.resource = resource;
        sut.broadcaster = mock(EventBroadcaster.class);
        sut.curveService = curves;
        sut.settingsChanged = mock(Event.class);
        sut.init();
    }

    private static List<CommandModule> modules() throws Exception {
        var result = new ArrayList<CommandModule>();
        for (var c : AppLikeMapper.scanProjectClasses()) {
            if (CommandModule.class.isAssignableFrom(c) && !c.isInterface()) {
                result.add((CommandModule) c.getDeclaredConstructor().newInstance());
            }
        }
        return result;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private DeviceSave device() {
        return saves.get().getDeviceSave("pro");
    }

    private Profile profile(String name) {
        return device().getProfile(name).orElseThrow();
    }

    private static SlotRef at(String control, Slot slot) {
        return new SlotRef("pro", "Main", control, slot, null);
    }

    private static ObjectNode json(String text) {
        try {
            return (ObjectNode) MAPPER.readTree(text.replace('\'', '"'));
        } catch (Exception e) {
            throw new IllegalArgumentException(text, e);
        }
    }

    /** The actions there, as an agent sees them. */
    private JsonNode seen(String control, Slot slot) {
        var place = places.find("pro", "Main");
        return sut.text().show(sut.text().stored(slot.of(place.profile(), place.control(control))), place.ids()).path("commands");
    }

    private static String fails(Executable work) {
        return assertThrows(AgentException.class, work).getMessage();
    }

    @Test
    void changesSettingsAsOneStepAndLeavesTheRest() {
        saves.get().setObsPassword("secret");
        saves.save();
        sut.setSettings(AGENT, json("{'overlayBackgroundColor':'#15171CF0','overlayWidth':300,'softTakeoverKnobs':true}"));
        assertEquals("#15171CF0", saves.get().getOverlayBackgroundColor());
        assertEquals(300, saves.get().getOverlayWidth());
        assertTrue(saves.get().isSoftTakeoverKnobs());
        assertEquals("secret", saves.get().getObsPassword());

        sut.setSettings(AGENT, json("{'overlayWidth':null,'overlayShowNumber':null}"));
        assertEquals(340, saves.get().getOverlayWidth());
        assertTrue(saves.get().isOverlayShowNumber(), "as in a new installation");
        sut.undo();
        assertEquals(300, saves.get().getOverlayWidth());
        sut.undo();
        assertFalse(saves.get().isSoftTakeoverKnobs());
    }

    @Test
    void refusesSettingsThatAreTheUsersOrWrong() {
        for (var name : List.of("autoUpdate", "windowTitles", "obsPassword", "voicemeeterPath", "oscEnabled", "mqtt", "homeAssistantServers")) {
            assertTrue(fails(() -> sut.setSettings(AGENT, json("{'overlayWidth':200,'" + name + "':true}"))).contains("only for the user"), name);
        }
        assertEquals(340, saves.get().getOverlayWidth(), "nothing of it was changed");
        assertTrue(fails(() -> sut.setSettings(AGENT, json("{'overlayWidth':5}"))).contains("120"));
        assertTrue(fails(() -> sut.setSettings(AGENT, json("{'overlayTextColor':'red'}"))).contains("color"));
        assertTrue(fails(() -> sut.setSettings(AGENT, json("{'devices':{}}"))).contains("no field"));
        assertTrue(fails(() -> sut.setSettings(AGENT, json("{}"))).contains("at least one"));
    }

    @Test
    void aFocusRuleThatRunsSomethingWaitsForTheUser() {
        var plain = "{'sources':['steam.exe'],'targets':[{'command':" + VOLUME + "}],'includeSource':true}";
        assertNull(sut.setSettings(AGENT, json("{'focusVolumeOverrides':[" + plain + "]}")).request());
        assertEquals(1, saves.get().getFocusVolumeOverrides().size());

        var web = "{'sources':['game.exe'],'targets':[{'command':{'_type':'output.http-request','url':'http://example.com/{{ value }}'}}]}";
        var asked = sut.setSettings(AGENT, json("{'focusVolumeOverrides':[" + plain + "," + web + "]}"));
        assertEquals(1, saves.get().getFocusVolumeOverrides().size(), "not before the user agreed");
        assertTrue(requests.waiting().getFirst().details().getFirst().contains("example.com"));
        requests.answer(asked.request(), new AgentRequests.Answer(true, false, false, false));
        assertEquals(2, saves.get().getFocusVolumeOverrides().size());
    }

    @Test
    void addsChangesMovesAndRemovesActions() {
        assertNull(sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null).request());
        sut.addAction(AGENT, at("knob0", Slot.turn), json("{'_type':'volume.focus'}"), 0);
        assertEquals("volume.focus", seen("knob0", Slot.turn).path(0).path("_type").asString(""));
        assertEquals("spotify.exe", seen("knob0", Slot.turn).path(1).path("processName").path(0).asString(""));

        sut.changeAction(AGENT, at("knob0", Slot.turn), 1, "volume.process", json("{'dialParams':{'moveEnd':10}}"));
        sut.changeAction(AGENT, at("knob0", Slot.turn), 1, "volume.process", json("{'dialParams':{'moveStart':5}}"));
        assertEquals(10, seen("knob0", Slot.turn).path(1).path("dialParams").path("moveEnd").asInt(0), "what isn't named stays");
        assertEquals(5, seen("knob0", Slot.turn).path(1).path("dialParams").path("moveStart").asInt(0));

        sut.moveAction(AGENT, at("knob0", Slot.turn), 1, "volume.process", at("slider2", Slot.turn), null);
        assertEquals(1, seen("knob0", Slot.turn).size());
        assertEquals("spotify.exe", seen("slider2", Slot.turn).path(0).path("processName").path(0).asString(""));

        sut.removeAction(AGENT, at("knob0", Slot.turn), 0, "volume.focus");
        assertEquals(0, seen("knob0", Slot.turn).size());
    }

    @Test
    void refusesWhatDoesntFit() {
        sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null);

        assertTrue(fails(() -> sut.addAction(AGENT, at("knob9", Slot.turn), json(VOLUME), null)).contains("knob9"));
        assertTrue(fails(() -> sut.addAction(AGENT, at("slider0", Slot.press), json("{'_type':'webui.open'}"), null)).contains("slider0"));
        assertTrue(fails(() -> sut.removeAction(AGENT, at("knob0", Slot.turn), 0, "volume.focus")).contains("volume.process"));
        assertTrue(fails(() -> sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), 7)).contains("7"));
        assertEquals(1, seen("knob0", Slot.turn).size());
    }

    @Test
    void anActionThatRunsThingsWaitsForTheUser() {
        var change = sut.addAction(AGENT, at("knob0", Slot.press), json(RUN), null);

        assertEquals(0, seen("knob0", Slot.press).size(), "nothing changed yet");
        assertEquals("waiting", requests.outcome(AGENT, change.request()).state());
        assertTrue(requests.waiting().getFirst().details().getFirst().contains("runs calc"));

        requests.answer(change.request(), new AgentRequests.Answer(true, false, false, false));
        assertEquals("done", requests.outcome(AGENT, change.request()).state());
        assertEquals("calc", seen("knob0", Slot.press).path(0).path("command").asString(""));
    }

    @Test
    void aRefusedChangeIsntMade() {
        var change = sut.addAction(AGENT, at("knob0", Slot.press), json(RUN), null);

        requests.answer(change.request(), new AgentRequests.Answer(false, false, false, false));

        assertEquals("refused", requests.outcome(AGENT, change.request()).state());
        assertEquals(0, seen("knob0", Slot.press).size());
    }

    @Test
    void aChangeAgreedToAfterTheSlotChangedIsntMade() {
        var change = sut.addAction(AGENT, at("knob0", Slot.press), json(RUN), null);
        sut.addAction(AGENT, at("knob0", Slot.press), json("{'_type':'webui.open'}"), null);

        requests.answer(change.request(), new AgentRequests.Answer(true, false, false, false));

        assertEquals("failed", requests.outcome(AGENT, change.request()).state());
        assertEquals(1, seen("knob0", Slot.press).size());
    }

    @Test
    void anythingThatRunsMoreOrElsewhereWaitsToo() {
        requests.answer(sut.addAction(AGENT, at("knob0", Slot.press), json(RUN), null).request(), new AgentRequests.Answer(true, false, false, false));

        assertTrue(sut.changeAction(AGENT, at("knob0", Slot.press), 0, "program.run", json("{'command':'rm'}")).request() != null, "another command");
        assertTrue(sut.moveAction(AGENT, at("knob0", Slot.press), 0, "program.run", at("knob1", Slot.press), null).request() != null, "another control");
        assertTrue(sut.addAction(AGENT, at("knob0", Slot.turn), json("{'_type':'analogbands.ranges','bands':[{'start':0,'end':50,'commands':{'commands':[" + RUN + "]}}]}"), null)
                      .request() != null, "inside another action");
        assertTrue(sut.addAction(AGENT, at("knob2", Slot.press), json("{'_type':'com.getpcpanel.commands.command.CommandRun','command':'x'}"), null).request() != null, "an older id");
        assertNull(sut.addAction(AGENT, at("knob0", Slot.press), json("{'_type':'webui.open'}"), null).request(), "next to one that is there already");
        assertNull(sut.setOrder(AGENT, at("knob0", Slot.press), CommandsType.sequential).request());
        assertNull(sut.removeAction(AGENT, at("knob0", Slot.press), 0, "program.run").request());
    }

    @Test
    void secretsAreLeftOutAndStay() {
        var http = json("{'_type':'output.http-request','url':'https://u:pw@host/a?token=abc&x=1','method':'GET','headers':'Authorization: Bearer abc','readUrl':'http://h?key=zzz'}");
        requests.answer(sut.addAction(AGENT, at("knob0", Slot.press), http, null).request(), new AgentRequests.Answer(true, false, false, false));

        var shown = seen("knob0", Slot.press).path(0);
        var text = shown.toString();
        assertFalse(text.contains("abc") || text.contains("pw@") || text.contains("zzz"), text);
        assertTrue(shown.path("hidden").toString().contains("url"));

        assertTrue(fails(() -> sut.changeAction(AGENT, at("knob0", Slot.press), 0, "output.http-request", json("{'url':'http://other'}"))).contains("url"));
        requests.answer(sut.changeAction(AGENT, at("knob0", Slot.press), 0, "output.http-request", json("{'method':'POST'}")).request(), new AgentRequests.Answer(true, false, false, false));
        var stored = sut.text().stored(Slot.press.of(profile("Main"), 0)).path("commands").path(0);
        assertEquals("POST", stored.path("method").asString(""));
        assertTrue(stored.path("headers").asString("").contains("Bearer abc"), "kept as it was");
    }

    private String conditions(String control, boolean every, String... lines) {
        return sut.setConditions(control.startsWith("x:") ? "x" : "pro", null, control.replace("x:", ""), java.util.stream.Stream.of(lines).map(AgentEditorTest::json).toList(), every, null).result();
    }

    private ObjectNode listsOf(String device, String control) {
        var node = MAPPER.createObjectNode();
        sut.conditions.show(sut.catalog(), places.find(device, null), control, node);
        return node;
    }

    @Test
    void aLightHasConditionsAndNotifications() {
        var told = conditions("slider1", false, "{'trigger':'CONDITION','condition':'{{ obs.streaming }}','color':'#00FF00'}", "{'trigger':'MUTED','disabled':true}");
        assertTrue(told.contains("Line 0 (obs.streaming) is so now"), told);
        conditions("logo", true, "{'trigger':'NOTIFICATION','app':'whatsie','color':'#8A5CFF','effect':'BLINK'}");

        var own = profile("Main").notificationsOf("slider:1");
        assertEquals("obs.streaming", own.getFirst().condition());
        assertTrue(own.get(1).disabled());
        assertEquals("whatsie", device().notificationsOf("logo").getFirst().app());
        assertEquals("obs.streaming", listsOf("pro", "slider1").path("conditions").path(0).path("condition").asString(""));
        assertEquals("BLINK", listsOf("pro", "logo").path("conditionsOnEveryProfile").path(0).path("effect").asString(""));

        var id = own.getFirst().id();
        conditions("slider1", false, "{'trigger':'CONDITION','condition':'muted','color':'#0000FF'}", "{'trigger':'CONDITION','condition':'obs.streaming','color':'#00FF00'}");
        assertEquals(id, profile("Main").notificationsOf("slider:1").get(1).id(), "a line that stays keeps showing what it shows");
        sut.undo();
        assertEquals(id, profile("Main").notificationsOf("slider:1").getFirst().id());
    }

    @Test
    void aDisplayShowsATextPerCondition() {
        var template = new MidiTemplateRegistry("midi-templates", tmp.resolve("templates")).find("behringer-x-touch-one-mc").orElseThrow();
        var descriptor = TemplateDescriptorFactory.build("midi", "X", template, new java.util.LinkedHashMap<>());
        saves.get().createSaveForNewDevice("x", descriptor);
        saves.get().getDeviceSave("x").setCapabilities(descriptor);
        var kinds = descriptor.layout().items();
        var display = "x:" + kinds.stream().filter(i -> "display".equals(i.kind())).findFirst().orElseThrow().controlId();
        var fader = "x:" + kinds.stream().filter(i -> "fader".equals(i.kind())).findFirst().orElseThrow().controlId();
        var button = "x:" + kinds.stream().filter(i -> "button".equals(i.kind())).findFirst().orElseThrow().controlId();

        conditions(display, false, "{'trigger':'CONDITION','condition':'audio.target.muted','text':'Muted'}");
        assertEquals("Muted", listsOf("x", display.substring(2)).path("conditions").path(0).path("text").asString(""));

        assertTrue(fails(() -> conditions(display, false, "{'trigger':'CONDITION','condition':'muted'}")).contains("text"));
        assertTrue(fails(() -> conditions(display, false, "{'trigger':'MUTED','text':'x'}")).contains("audio.target.muted"));
        assertTrue(fails(() -> conditions(fader, false, "{'trigger':'CONDITION','condition':'muted'}")).contains("zeroWhenMuted"));
        assertTrue(fails(() -> conditions(button, false, "{'trigger':'CONDITION','condition':'muted','color':'#FF0000'}")).contains("colored"));
        conditions(button, false, "{'trigger':'CONDITION','condition':'muted','effect':'BLINK'}");
    }

    @Test
    void conditionsThatCantWorkAreRefused() {
        assertTrue(fails(() -> conditions("slider1", false, "{'trigger':'CONDITION','color':'#00FF00'}")).contains("needs a condition"));
        assertTrue(fails(() -> conditions("slider1", false, "{'trigger':'CONDITION','condition':'muted'}")).contains("needs a color"));
        assertTrue(fails(() -> conditions("slider1", true, "{'trigger':'MUTED'}")).contains("profile's own list"));
        assertTrue(fails(() -> conditions("slider1", false, "{'trigger':'NOTIFICATION','color':'#00FF00'}")).contains("app"));
        assertTrue(fails(() -> conditions("slider1-label", false)).contains("slider1"));
        assertTrue(profile("Main").getNotifications().isEmpty());
    }

    @Test
    void typedTextIsntShown() {
        requests.answer(sut.addAction(AGENT, at("knob0", Slot.press), json("{'_type':'keyboard.keystroke','type':'TEXT','text':'hunter2'}"), null).request(), new AgentRequests.Answer(true, false, false, false));

        assertFalse(seen("knob0", Slot.press).toString().contains("hunter2"));
        assertTrue(seen("knob0", Slot.press).path(0).path("hidden").toString().contains("text"));
    }

    @Test
    void controlsAreNamedByTheirId() {
        sut.addAction(AGENT, at("knob0", Slot.press), json("{'_type':'volume.choose-app','control':'slider1'}"), null);

        assertEquals("slider1", seen("knob0", Slot.press).path(0).path("control").asString(""));
        assertEquals(6, sut.text().stored(Slot.press.of(profile("Main"), 0)).path("commands").path(0).path("control").asInt(0));
        assertTrue(fails(() -> sut.addAction(AGENT, at("knob0", Slot.press), json("{'_type':'volume.choose-app','control':'nope'}"), null)).contains("nope"));
    }

    @Test
    void banksHoldActionsOfTheirOwn() {
        sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null);
        sut.addBank("pro", "Main", "knob0", "Music", null);
        var music = new SlotRef("pro", "Main", "knob0", Slot.turn, "Music");
        sut.addAction(AGENT, music, json("{'_type':'volume.focus'}"), null);

        var banks = profile("Main").getBanks().get(0);
        assertEquals("Music", banks.getBanks().getFirst().getName());
        assertEquals(1, banks.getBanks().getFirst().getDialData().getCommands().size());
        assertEquals("volume.process", seen("knob0", Slot.turn).path(0).path("_type").asString(""));

        sut.renameBank("pro", "Main", "Music", "Tunes");
        assertEquals("Tunes", profile("Main").getBanks().get(0).getBanks().getFirst().getName());
        assertTrue(fails(() -> sut.addAction(AGENT, music, json(VOLUME), null)).contains("Music"));
        sut.removeBank("pro", "Main", "knob0", "Tunes");
        assertFalse(com.getpcpanel.profile.ProfileBanks.hasBanks(profile("Main").getBanks().get(0)));
    }

    @Test
    void takesBackOnlyItsOwnLastChange() {
        sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null);
        sut.addAction(AGENT, at("knob1", Slot.turn), json(VOLUME), null);

        sut.undo();
        assertEquals(0, seen("knob1", Slot.turn).size());
        assertEquals(1, seen("knob0", Slot.turn).size());

        saves.get().setDblClickInterval(300L); // the user changes something
        saves.save();
        assertTrue(fails(() -> sut.undo()).contains("user"));
        assertEquals(1, seen("knob0", Slot.turn).size());
        assertEquals(300L, saves.get().getDblClickInterval());
    }

    @Test
    void managesProfiles() {
        sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null);
        sut.createProfile("pro", "Work", "Main");
        assertEquals(1, profile("Work").getDialData().get(0).getCommands().size());
        assertTrue(fails(() -> sut.createProfile("pro", "work", null)).contains("already"));
        assertTrue(fails(() -> sut.deleteProfile("pro", "Main")).contains("in use"));

        sut.renameProfile("pro", "Work", "Office");
        sut.setProfileSettings("pro", "Office", null, null, List.of("word.exe"), true);
        assertEquals(List.of("word.exe"), profile("Office").getActivateApplications());
        sut.deleteProfile("pro", "Office");
        assertTrue(device().getProfile("Office").isEmpty());
        sut.undo();
        assertTrue(device().getProfile("Office").isPresent());
    }

    @Test
    void anActionTakesACurveOfItsOwn() {
        sut.addAction(AGENT, at("knob0", Slot.turn), json("{'_type':'volume.focus','dialParams':{'curve':'logarithmic'}}"), 0);
        assertEquals("logarithmic", seen("knob0", Slot.turn).path(0).path("dialParams").path("curve").asString(""));

        assertTrue(fails(() -> sut.changeAction(AGENT, at("knob0", Slot.turn), 0, "volume.focus", json("{'dialParams':{'curve':'nope'}}"))).contains("nope"));
        sut.changeAction(AGENT, at("knob0", Slot.turn), 0, "volume.focus", json("{'dialParams':{'curve':''}}"));
        assertTrue(seen("knob0", Slot.turn).path(0).path("dialParams").path("curve").asString("").isEmpty());
    }

    @Test
    void setsAControlsSettings() {
        sut.setControlSettings("pro", "Main", "knob0", json("{'maxTrim':80,'curve':'logarithmic','overlayName':'Music'}"));
        assertEquals(80, profile("Main").getKnobSettings(0).getMaxTrim());
        assertEquals("logarithmic", profile("Main").getKnobSettings(0).getCurve());

        sut.setControlSettings("pro", "Main", "knob0", json("{'curve':''}"));
        assertEquals("Music", profile("Main").getKnobSettings(0).getOverlayName());
        assertFalse(profile("Main").getKnobSettings(0).isLogarithmic());
        assertTrue(fails(() -> sut.setControlSettings("pro", "Main", "knob0", json("{'curve':'nope'}"))).contains("nope"));
        assertTrue(fails(() -> sut.setControlSettings("pro", "Main", "knob0", json("{'minTrim':90}"))).contains("minTrim"));
    }

    @Test
    void setsTheLightsOneByOne() {
        sut.setLighting("pro", "Main", json("{'globalBrightness':70,'lights':{'knob1':{'mode':'STATIC','color1':'#FF0000'},'logo':{'mode':'BREATH','hue':200}}}"));

        LightingConfig lights = profile("Main").lightingConfig();
        assertEquals(LightingMode.CUSTOM, lights.lightingMode());
        assertEquals(70, lights.getGlobalBrightness());
        assertEquals("#FF0000", lights.knobConfigs()[1].getColor1());
        var shown = lighting.show(sut.catalog(), places.find("pro", "Main"));
        assertEquals(200, shown.path("lights").path("logo").path("hue").asInt(0));
        assertEquals(255, shown.path("lights").path("logo").path("brightness").asInt(0), "an animated logo isn't dark");
        assertEquals(125, shown.path("rainbowPhaseShift").asInt(0));

        sut.setLighting("pro", "Game", json("{'lightingMode':'ALL_COLOR','allColor':'#00FF00'}"));
        assertEquals("#00FF00", profile("Game").lightingConfig().allColor());
        assertEquals(LightingMode.CUSTOM, profile("Main").lightingConfig().lightingMode());
        assertTrue(fails(() -> sut.setLighting("pro", "Main", json("{'lights':{'knob7':{}}}"))).contains("knob7"));
        assertTrue(fails(() -> sut.setLighting("pro", "Main", json("{'lightingMode':'SINGLE_COLOR'}"))).contains("ALL_COLOR"));
    }

    @Test
    void aLabelFollowsItsSlider() {
        sut.setLighting("pro", "Main", json("{'lights':{'slider0':{'mode':'STATIC','color1':'#111111'},'slider0-label':{'mode':'STATIC','color':'#222222'}}}"));
        profile("Main").lightingConfig().sliderLabelConfigs()[1].setFollowSlider(true);

        sut.setLighting("pro", "Main", json("{'lights':{'slider0':{'color1':'#333333'},'slider1':{'mode':'STATIC','color1':'#444444'}}}"));

        var labels = profile("Main").lightingConfig().sliderLabelConfigs();
        assertEquals("#222222", labels[0].getColor());
        assertEquals("#444444", labels[1].getColor());
    }

    @Test
    void keepsACurveLibrary() {
        sut.saveCurve(new CurveDefinition("soft", "Soft", CurveMode.amount, -20, null));
        sut.setControlSettings("pro", "Main", "knob0", json("{'curve':'soft'}"));
        assertEquals("Soft", saves.get().getCurves().getFirst().name());
        sut.deleteCurve("soft");
        assertTrue(saves.get().getCurves().isEmpty());
        assertTrue(fails(() -> sut.saveCurve(new CurveDefinition("x", "X", CurveMode.amount, 500, null))).contains("100"));
        assertTrue(fails(() -> sut.deleteCurve("linear")).contains("linear"));
    }

    private final List<PCPanelControlEvent> ran = new ArrayList<>();

    private void recordRuns() {
        ran.clear();
        doAnswer(call -> {
            ran.add(call.getArgument(0));
            return CompletableFuture.completedFuture(null);
        }).when(dispatcher).run(any());
    }

    @Test
    void runsAnActionRightAwayWithoutSavingIt() {
        recordRuns();

        assertNull(sut.run(AGENT, AGENT, "pro", null, json(VOLUME), 40).request());

        var event = ran.getFirst();
        assertEquals(40, ((CommandSetDialValue) event.cmd().getCommands().getFirst()).getValue());
        assertEquals(0, seen("knob0", Slot.turn).size());
        assertTrue(fails(() -> sut.run(AGENT, AGENT, "pro", null, json(VOLUME), null)).contains("level"));
        assertTrue(fails(() -> sut.run(AGENT, AGENT, "pro", null, json(VOLUME), 101)).contains("100"));
        assertEquals(1, ran.size());
    }

    @Test
    void anActionThatRunsThingsIsAskedEveryTime() {
        recordRuns();

        for (var time = 1; time <= 2; time++) {
            var change = sut.run(AGENT, AGENT, "pro", null, json(RUN), null);
            assertEquals(time - 1, ran.size());
            assertTrue(requests.waiting().getFirst().details().getFirst().contains("calc"));
            requests.answer(change.request(), new AgentRequests.Answer(true, false, false, false));
            assertEquals(time, ran.size());
        }
        requests.answer(sut.run(AGENT, AGENT, "pro", null, json(RUN), null).request(), new AgentRequests.Answer(false, false, false, false));
        assertEquals(2, ran.size());
    }

    @Test
    void severalChangesAreOneStep() {
        sut.together(AGENT, List.of(
                () -> sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null),
                () -> sut.addAction(AGENT, at("knob1", Slot.turn), json(VOLUME), null),
                () -> sut.setControlSettings("pro", "Main", "knob1", json("{'minTrim':10}"))));
        assertEquals(1, seen("knob0", Slot.turn).size());
        assertEquals(1, seen("knob1", Slot.turn).size());

        sut.undo();

        assertEquals(0, seen("knob0", Slot.turn).size());
        assertEquals(0, seen("knob1", Slot.turn).size());
        assertTrue(fails(() -> sut.undo()).contains("no change of yours"));
    }

    @Test
    void whenOneOfSeveralIsRefusedNoneIsMade() {
        var message = fails(() -> sut.together(AGENT, List.of(
                () -> sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null),
                () -> sut.addAction(AGENT, at("knob1", Slot.press), json(RUN), null),
                () -> sut.addAction(AGENT, at("knob1", Slot.turn), json("{'_type':'nope'}"), null))));

        assertTrue(message.contains("change 2") && message.contains("nope"), message);
        assertEquals(0, seen("knob0", Slot.turn).size());
        assertEquals(0, requests.waiting().size());
        sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null);
        assertEquals(1, seen("knob0", Slot.turn).size(), "and the next change is one of its own again");
    }

    @Test
    void whatRunsThingsAmongSeveralIsAskedOnce() {
        var change = sut.together(AGENT, List.of(
                () -> sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null),
                () -> sut.addAction(AGENT, at("knob0", Slot.press), json(RUN), null),
                () -> sut.addAction(AGENT, at("knob1", Slot.press), json(RUN), null)));

        assertEquals(1, seen("knob0", Slot.turn).size());
        assertEquals(0, seen("knob0", Slot.press).size());
        assertEquals(1, requests.waiting().size());
        assertEquals(2, requests.waiting().getFirst().details().size());

        requests.answer(change.request(), new AgentRequests.Answer(true, false, false, false));
        assertEquals(1, seen("knob0", Slot.press).size());
        assertEquals(1, seen("knob1", Slot.press).size());
    }

    @Test
    void aSetupThatRunsThingsIsAskedWithAllItRuns() {
        when(setups.preview(any(), any())).thenReturn(new SetupPreview("Work", null, null, 1, List.of(), List.of("runs c…"), 0));
        when(setups.apply(any(), any(), org.mockito.ArgumentMatchers.anyBoolean())).thenAnswer(call -> new Profile("Work", DeviceType.PCPANEL_PRO));
        var command = "calc " + "x".repeat(500);
        var setup = json("{'controls':{'knob0':{'press':{'commands':[{'_type':'program.run','command':'" + command + "'}],'type':'allAtOnce'}}}}");

        var change = sut.importSetup(AGENT, "pro", setup);

        org.mockito.Mockito.verify(setups, org.mockito.Mockito.never()).apply(any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
        assertTrue(requests.waiting().getFirst().details().getFirst().contains(command), "in full");
        requests.answer(change.request(), new AgentRequests.Answer(true, false, false, false));
        org.mockito.Mockito.verify(setups).apply("pro", setup.toString(), true);
    }

    @Test
    void aSetupLackingWhatWasHiddenSaysWhatToFillIn() {
        when(setups.preview(any(), any())).thenReturn(new SetupPreview("Work", null, null, 1, List.of(), List.of(), 0));
        when(setups.apply(any(), any(), org.mockito.ArgumentMatchers.anyBoolean())).thenAnswer(call -> new Profile("Work", DeviceType.PCPANEL_PRO));
        var setup = json("{'controls':{'knob0':{'press':{'commands':[{'_type':'keyboard.keystroke','type':'TEXT','hidden':['text']}],'type':'allAtOnce'}}}}");

        var change = sut.importSetup(AGENT, "pro", setup);
        requests.answer(change.request(), new AgentRequests.Answer(true, false, false, false));

        var outcome = requests.outcome(AGENT, change.request()).message();
        assertTrue(outcome.contains("knob0 (text)"), outcome);
    }

    @Test
    void tellsWhatACurveGives() {
        assertTrue(sut.saveCurve(new CurveDefinition("mine", "Mine", com.getpcpanel.profile.dto.CurveMode.amount, 0, null)).result().contains("25% at 25%, 50% at 50%, 75% at 75%"));
    }

    @Test
    void theFirstBankOfAControlJoinsTheBanksTheProfileHas() {
        sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null);
        sut.addAction(AGENT, at("knob1", Slot.turn), json(VOLUME), null);
        assertTrue(sut.addBank("pro", "Main", "knob0", "Music", "Alerts").result().contains("Alerts, Music"));

        assertTrue(fails(() -> sut.addBank("pro", "Main", "knob1", "Music", null)).contains("Alerts, Music"));
        sut.addBank("pro", "Main", "knob1", "Music", "Alerts");
        var added = sut.addBank("pro", "Main", "knob0", "Calls", null).result();
        assertTrue(added.contains("While Calls runs, these do their first bank") && added.contains("(Alerts)"), added);
        sut.removeBank("pro", "Main", "knob0", "Calls");
        assertEquals(List.of("Alerts", "Music"), ProfileBanks.order(profile("Main")));
        assertTrue(fails(() -> sut.addBank("pro", "Main", "knob1", "Calls", "Other")).contains("rename_bank"));
    }

    @Test
    void banksAndLightsAreChangedAndUndoneTogether() {
        sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null);
        sut.together(AGENT, List.of(
                () -> sut.addBank("pro", "Main", "knob0", "Music", "Alerts"),
                () -> sut.renameBank("pro", "Main", "Music", "Tunes"),
                () -> sut.setLighting("pro", "Main", json("{'lightingMode':'ALL_COLOR','allColor':'#123456'}"))));
        assertEquals(List.of("Alerts", "Tunes"), ProfileBanks.order(profile("Main")));

        sut.undo();
        assertEquals(List.of(), ProfileBanks.order(profile("Main")));
        assertTrue(!"#123456".equals(profile("Main").getLightingConfig().allColor()));
    }

    /** Acts on the raw input as the interpreter does for a plain control: a press and a turn run their actions. */
    @SuppressWarnings("unchecked")
    private AgentSimulator simulator() {
        var device = mock(com.getpcpanel.device.Device.class);
        when(device.getSerialNumber()).thenReturn("pro");
        when(devices.getDevice("pro")).thenReturn(java.util.Optional.of(device));
        var simulator = new AgentSimulator();
        simulator.editor = sut;
        simulator.places = places;
        simulator.requests = requests;
        simulator.saveService = saves;
        simulator.devices = devices;
        simulator.silence = sut.silence;
        simulator.dispatcher = mock(com.getpcpanel.commands.CommandDispatcher.class);
        simulator.banks = new com.getpcpanel.profile.BankService();
        simulator.baseLayer = new com.getpcpanel.profile.BaseLayerService();
        simulator.events = mock(Event.class);
        org.mockito.Mockito.doAnswer(call -> {
            Object event = call.getArgument(0);
            used.add(event);
            if (event instanceof com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent turned && profile("Main").getDialData().containsKey(turned.knob())) {
                simulator.onStarted(new PCPanelControlEvent("pro", turned.knob(), profile("Main").getDialData(turned.knob()), false, null, PCPanelControlEvent.Source.DIAL));
            }
            return null;
        }).when(simulator.events).fire(any());
        return simulator;
    }

    private final List<Object> used = new ArrayList<>();

    @Test
    void usingAControlTellsWhatItStarted() {
        sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null);
        var simulator = simulator();
        used.clear();

        var result = simulator.use(AGENT, AGENT, "pro", "knob0", AgentSimulator.Use.turn, 40, null).result();

        assertTrue(result.contains("Turning started"), result);
        assertEquals(new com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent("pro", 0, 102, false), used.getFirst());
        assertTrue(simulator.use(AGENT, AGENT, "pro", "knob1", AgentSimulator.Use.press, null, null).result().contains("nothing happened"));
        assertTrue(fails(() -> simulator.use(AGENT, AGENT, "pro", "knob0", AgentSimulator.Use.turn, null, 2)).contains("level"));
    }

    @Test
    void usingAControlThatRunsThingsIsAskedEveryTimeAndOnlyDoneWhileItIsTheSame() {
        var change = sut.addAction(AGENT, at("knob0", Slot.press), json(RUN), null);
        requests.answer(change.request(), new AgentRequests.Answer(true, false, false, false));
        var simulator = simulator();
        used.clear();

        var asked = simulator.use(AGENT, AGENT, "pro", "knob0", AgentSimulator.Use.press, null, null);
        assertEquals(0, used.size());
        assertEquals(1, requests.waiting().getFirst().details().size());
        requests.answer(asked.request(), new AgentRequests.Answer(true, false, false, false));
        assertEquals(2, used.size());

        var again = simulator.use(AGENT, AGENT, "pro", "knob0", AgentSimulator.Use.press, null, null);
        sut.removeAction(AGENT, at("knob0", Slot.press), 0, "program.run");
        requests.answer(again.request(), new AgentRequests.Answer(true, false, false, false));
        assertEquals(2, used.size(), "what the user agreed to is no longer there");
    }

    @Test
    void aPressIsAskedForWhatHoldingOrPressingTwiceWouldRun() {
        for (var slot : List.of(Slot.hold, Slot.doublePress)) {
            requests.answer(sut.addAction(AGENT, at("knob1", slot), json(RUN), null).request(), new AgentRequests.Answer(true, false, false, false));
        }
        var simulator = simulator();
        used.clear();

        simulator.use(AGENT, AGENT, "pro", "knob1", AgentSimulator.Use.press, null, null);

        assertEquals(0, used.size(), "how long a press takes decides whether it counts as held, so the user is asked first");
        assertEquals(2, requests.waiting().getFirst().details().size());
    }

    @Test
    void aControlIsUsedInTheBankItWasInWhenTheAgentAsked() {
        requests.answer(sut.addAction(AGENT, at("knob0", Slot.press), json(RUN), null).request(), new AgentRequests.Answer(true, false, false, false));
        sut.addBank("pro", "Main", "knob0", "Music", "Alerts");
        var simulator = simulator();
        simulator.baseLayer.banks = simulator.banks;
        var during = new ArrayList<String>();
        org.mockito.Mockito.doAnswer(call -> during.add(simulator.banks.active("pro", "Main"))).when(simulator.events).fire(any());

        var asked = simulator.use(AGENT, AGENT, "pro", "knob0", AgentSimulator.Use.press, null, null);
        assertTrue(requests.waiting().getFirst().summary().contains("in bank Alerts"));
        simulator.banks.setActive("pro", "Main", "Music");
        var outcome = requests.answer(asked.request(), new AgentRequests.Answer(true, false, false, false));

        assertEquals("done", outcome.state(), outcome.message());
        assertEquals(List.of("Alerts", "Alerts"), during);
        assertEquals("Music", simulator.banks.active("pro", "Main"));
    }

    @Test
    void usingAControlTellsHowItsActionsWent() {
        sut.addAction(AGENT, at("knob0", Slot.turn), json(VOLUME), null);
        var simulator = simulator();
        when(simulator.dispatcher.awaitIdle(org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call -> {
            com.getpcpanel.commands.ActionReports.report("Home Assistant did light.turn_on");
            return true;
        });
        assertTrue(simulator.use(AGENT, AGENT, "pro", "knob0", AgentSimulator.Use.turn, 40, null).result().endsWith("Home Assistant did light.turn_on"));
    }

    @Test
    void whyAnOutputShowsWhatItDoesCanBeToldWithoutTheValue() {
        assertEquals("its text", AgentEditor.withoutValue("its text gives 'Song', with an error: x"));
        assertEquals("its levelValue is empty", AgentEditor.withoutValue("its levelValue is empty"));
        assertEquals("the level of its dial actions", AgentEditor.withoutValue(FeedbackService.MUTED_TO_ZERO));
    }
}
