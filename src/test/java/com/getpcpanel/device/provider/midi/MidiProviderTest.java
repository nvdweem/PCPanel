package com.getpcpanel.device.provider.midi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.util.TypeLiteral;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec;
import com.getpcpanel.device.feedback.FeedbackOutputs;

import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceConnectedEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceDisconnectedEvent;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

@DisplayName("MIDI provider (fake transport, no hardware)")
class MidiProviderTest {
    private MidiProvider provider;
    private FakeMidiTransport transport;
    private RecordingEvent events;
    private Save save;

    @BeforeEach
    void setUp() {
        provider = new MidiProvider();
        transport = new FakeMidiTransport();
        events = new RecordingEvent();
        save = new Save();
        provider.transport = transport;
        provider.templates = new com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry("midi-templates-test",
                java.nio.file.Path.of("target", "no-user-templates"));
        provider.eventBus = events;
        provider.reconcileRunner = Runnable::run;
        provider.saveService = new SaveService() {
            @Override public Save get() { return save; }
            @Override public void save() { saves.incrementAndGet(); }
        };
        transport.onAdd = this::added; // only a device that was added opens
    }

    /** Adds the device on port {@code port}, as Add a device does, unless it was added already. */
    private void added(String port) {
        var id = MidiProvider.deviceIdFor(port);
        if (save.getDeviceSave(id) == null) {
            var ds = new com.getpcpanel.profile.DeviceSave(save, "midi", () -> com.getpcpanel.profile.dto.LightingConfig.createAllColor("#0065FF"));
            ds.setDisplayName(port);
            ds.setProviderId(MidiProvider.PROVIDER_ID);
            save.getDevices().put(id, ds);
        }
    }

    private final java.util.concurrent.atomic.AtomicInteger saves = new java.util.concurrent.atomic.AtomicInteger();

    private String startAndOpenOne() {
        transport.addInput("nanoKONTROL", "Korg");
        provider.start();
        return MidiProvider.deviceIdFor("nanoKONTROL");
    }

    @Test
    void autoDiscoveryOpensInputAndFiresConnectWithEmptyDescriptor() {
        var id = startAndOpenOne();
        var connect = events.first(DeviceConnectedEvent.class);
        assertNotNull(connect, "an auto-discovered MIDI input must fire a connect event");
        assertEquals(id, connect.serialNum());
        var d = connect.descriptor();
        assertEquals("midi", d.providerId());
        assertEquals("midi", d.deviceKindId());
        assertEquals("nanoKONTROL", d.displayName());
        // Starts with no controls; grows as messages arrive.
        assertEquals(0, d.analogInputs().size());
        assertEquals(0, d.digitalInputs().size());
        assertNull(d.globalLighting(), "MIDI device is lightless (no output until Phase 6)");
    }

    @Test
    void controlChangeGrowsDescriptorAndEmitsNormalizedKnobRotate() {
        var id = startAndOpenOne();
        events.clear();

        transport.feed(0xB0, 7, 127); // CC7 ch0 full

        // Descriptor grew: a new connect event carries the learned analog input.
        var connect = events.last(DeviceConnectedEvent.class);
        assertNotNull(connect);
        assertEquals(1, connect.descriptor().analogInputs().size());
        var spec = connect.descriptor().analogInputs().get(0);
        assertEquals("cc7.ch0", spec.id());
        assertEquals(AnalogKind.KNOB, spec.kind());
        assertEquals(0, spec.sourceMin());
        assertEquals(127, spec.sourceMax());

        // And a normalized KnobRotateEvent at the assigned index.
        var knobs = events.all(KnobRotateEvent.class);
        assertEquals(1, knobs.size());
        assertEquals(id, knobs.get(0).serialNum());
        assertEquals(0, knobs.get(0).knob());
        assertEquals(255, knobs.get(0).value()); // 127 -> 255
    }

    @Test
    void noteOnAndNoteOffEmitButtonPressAndRelease() {
        startAndOpenOne();
        events.clear();

        transport.feed(0x90, 36, 100); // NOTE_ON ch0 note36 -> press
        transport.feed(0x80, 36, 0);   // NOTE_OFF -> release

        var buttons = events.all(ButtonPressEvent.class);
        assertEquals(2, buttons.size());
        assertEquals(0, buttons.get(0).button());
        assertTrue(buttons.get(0).pressed());
        assertFalse(buttons.get(1).pressed());

        // The note became a DigitalInputSpec in the grown descriptor.
        var connect = events.last(DeviceConnectedEvent.class);
        assertEquals(1, connect.descriptor().digitalInputs().size());
        assertEquals("note36.ch0", connect.descriptor().digitalInputs().get(0).id());
    }

    @Test
    void noteOnVelocityZeroIsRelease() {
        startAndOpenOne();
        events.clear();
        transport.feed(0x90, 36, 0); // NOTE_ON velocity 0 == release
        var buttons = events.all(ButtonPressEvent.class);
        assertEquals(1, buttons.size());
        assertFalse(buttons.get(0).pressed());
    }

    @Test
    void ccAndNoteDoNotShareIndices() {
        startAndOpenOne();
        events.clear();
        transport.feed(0xB0, 7, 64);   // CC -> analog index 0
        transport.feed(0x90, 36, 100); // NOTE -> digital index 0 (separate space)

        var connect = events.last(DeviceConnectedEvent.class);
        var analog = connect.descriptor().analogInputs();
        var digital = connect.descriptor().digitalInputs();
        assertEquals(1, analog.size());
        assertEquals(1, digital.size());
        assertEquals(0, analog.get(0).index());
        assertEquals(0, digital.get(0).index());
        // Distinct ids -> the rest of the app keys analog idx 0 and digital idx 0 to different controls.
        assertEquals("cc7.ch0", analog.get(0).id());
        assertEquals("note36.ch0", digital.get(0).id());
    }

    @Test
    void indexStableAcrossRepeatedMessages() {
        startAndOpenOne();
        events.clear();
        transport.feed(0xB0, 7, 10);
        transport.feed(0xB0, 8, 10); // a second CC -> index 1
        transport.feed(0xB0, 7, 20); // CC7 again -> still index 0

        var knobs = events.all(KnobRotateEvent.class);
        assertEquals(3, knobs.size());
        assertEquals(0, knobs.get(0).knob());
        assertEquals(1, knobs.get(1).knob());
        assertEquals(0, knobs.get(2).knob()); // stable
    }

    @Test
    void descriptorOnlyGrowsOncePerControl() {
        startAndOpenOne();
        events.clear();
        transport.feed(0xB0, 7, 10);
        transport.feed(0xB0, 7, 20);
        transport.feed(0xB0, 7, 30);

        // Only the first CC7 grew the descriptor (one extra connect event); the rest are value updates.
        assertEquals(1, events.all(DeviceConnectedEvent.class).size());
        assertEquals(3, events.all(KnobRotateEvent.class).size());
    }

    @Test
    void unknownMessagesAreIgnored() {
        startAndOpenOne();
        events.clear();
        transport.feed(0xE0, 0, 64); // pitch-bend
        transport.feed(0xC0, 5, 0);  // program-change
        transport.feed(0xF8, 0, 0);  // clock

        assertEquals(0, events.all(KnobRotateEvent.class).size());
        assertEquals(0, events.all(ButtonPressEvent.class).size());
        assertEquals(0, events.all(DeviceConnectedEvent.class).size());
    }

    @Test
    void emptyDeviceListDegradesGracefully() {
        // No inputs at all (a broken/absent MIDI backend): start must not throw and fire nothing.
        provider.start();
        assertEquals(0, events.all(DeviceConnectedEvent.class).size());
        assertTrue(provider.detected().isEmpty());
    }

    @Test
    void listInputsThrowingDoesNotCrashStart() {
        transport.failListing = true;
        provider.start(); // must swallow the Throwable
        assertEquals(0, events.all(DeviceConnectedEvent.class).size());
    }

    @Test
    void transportErrorFiresDisconnect() {
        var id = startAndOpenOne();
        events.clear();
        transport.fail(new RuntimeException("cable yanked"));

        var disc = events.first(DeviceDisconnectedEvent.class);
        assertNotNull(disc);
        assertEquals(id, disc.serialNum());
    }

    @Test
    void messagesPersistLearnedIndexMap() {
        var id = startAndOpenOne();
        transport.feed(0xB0, 7, 64);
        transport.feed(0x90, 36, 100);

        var ds = save.getDeviceSave(id);
        assertNotNull(ds);
        assertEquals("midi", ds.getProviderId());
        var cfg = ds.getProviderConfig();
        assertNotNull(cfg);
        assertEquals("nanoKONTROL", cfg.get(MidiProvider.CFG_NAME));
        assertEquals("0", cfg.get("cc7.ch0"));
        assertEquals("0", cfg.get("note36.ch0"));
    }

    @Test
    void aNewDeviceIsNamedAfterItsPort() {
        var id = startAndOpenOne();
        transport.feed(0xB0, 7, 64);

        assertEquals("nanoKONTROL", save.getDeviceSave(id).getDisplayName());
        assertEquals("nanoKONTROL 2", MidiProvider.freeDisplayName(save, "nanoKONTROL"));
    }

    @Test
    void reconnectRehydratesPersistedIndicesStably() {
        var id = startAndOpenOne();
        transport.feed(0xB0, 7, 64);
        transport.feed(0xB0, 8, 64); // cc8 -> index 1
        provider.stop();
        transport.resetConnection();
        events.clear();

        // Fresh process: the persisted save survives; reconnecting must keep cc8 at index 1.
        provider.start();
        var connect = events.first(DeviceConnectedEvent.class);
        assertNotNull(connect, "persisted MIDI device reconnects on rescan");
        assertEquals(id, connect.serialNum());
        // The descriptor is rehydrated with both learned controls.
        assertEquals(2, connect.descriptor().analogInputs().size());

        transport.feed(0xB0, 8, 100); // cc8 again -> still index 1
        var knobs = events.all(KnobRotateEvent.class);
        assertEquals(1, knobs.get(knobs.size() - 1).knob());
    }

    @Test
    void detectedReportsConnectedState() {
        startAndOpenOne();
        var detected = provider.detected();
        assertEquals(1, detected.size());
        assertEquals("nanoKONTROL", detected.get(0).name());
        assertTrue(detected.get(0).connected());
    }

    @Test
    void unpluggedDeviceIsDisconnectedOnRescan() {
        startAndOpenOne();
        events.clear();

        transport.removeInput("nanoKONTROL"); // user unplugs the controller
        provider.rescan();

        assertNotNull(events.first(DeviceDisconnectedEvent.class), "an unplugged MIDI device must disconnect on rescan");
        assertTrue(provider.detected().isEmpty(), "and no longer be reported as connected");
    }

    @Test
    void rescanReopensAReconnectedDevice() {
        startAndOpenOne();
        transport.removeInput("nanoKONTROL");
        provider.rescan(); // disconnect the unplugged device
        events.clear();

        transport.addInput("nanoKONTROL", "Korg"); // plug it back in
        provider.rescan();

        assertNotNull(events.first(DeviceConnectedEvent.class), "re-plugging a previously-unplugged device reopens it");
    }

    @Test
    void transientListingFailureDoesNotDisconnectHealthyDevices() {
        startAndOpenOne();
        events.clear();

        transport.failListing = true; // a transient backend hiccup: enumeration throws
        provider.rescan();

        assertNull(events.first(DeviceDisconnectedEvent.class), "a failed enumeration must not be treated as 'all unplugged'");
        transport.failListing = false;
        assertFalse(provider.detected().isEmpty(), "the device is still there once enumeration recovers");
    }

    @Test
    void failedOpenIsLoggedOnceAndRetried() {
        transport.addInput("X-Touch One", "Behringer");
        transport.failOpens = 2;

        provider.rescan();
        provider.rescan();
        assertNull(events.first(DeviceConnectedEvent.class), "a port that fails to open is not connected");
        assertEquals(1, provider.openFailuresWarned(), "the failure is warned about once, not on every rescan");

        provider.rescan();
        assertNotNull(events.first(DeviceConnectedEvent.class), "the next rescan retries and connects");
    }

    @Test
    void detectedReportsWhyAPortDidNotOpen() {
        transport.addInput("X-Touch One", "Behringer");
        transport.failOpens = 1;
        provider.rescan();

        assertEquals("in use by another program", provider.detected().getFirst().problem());

        provider.rescan();
        assertNull(provider.detected().getFirst().problem(), "the problem clears once the port opens");
    }

    @Test
    void legacyJavaxIdIsAdopted() {
        transport.onAdd = port -> {
        }; // saved under the old id only
        var legacy = new com.getpcpanel.profile.DeviceSave(save, MidiProvider.PROVIDER_ID, () -> null);
        legacy.setProviderConfig(new java.util.LinkedHashMap<>(java.util.Map.of(MidiProvider.CFG_NAME, "nanoKONTROL", "cc7.ch0", "0")));
        save.getDevices().put("midi:nanoKONTROL | Korg", legacy);

        startAndOpenOne();

        assertNull(save.getDeviceSave("midi:nanoKONTROL | Korg"), "the old key is gone");
        assertEquals(legacy, save.getDeviceSave(MidiProvider.deviceIdFor("nanoKONTROL")), "its settings moved to the new id");
        assertEquals(1, events.first(DeviceConnectedEvent.class).descriptor().analogInputs().size(), "learned controls survive");
    }

    @Test
    void templateDeviceUsesTemplateDescriptor() {
        var id = startAndOpenOne();
        provider.setTemplate(id, "builtin");

        var d = events.all(DeviceConnectedEvent.class).getLast().descriptor();
        assertEquals("midi-template:builtin", d.deviceKindId());
        assertNotNull(d.layout());
        assertEquals(1, d.analogInputs().size());
        assertEquals(1, d.digitalInputs().size());
        assertEquals("builtin", save.getDeviceSave(id).getProviderConfig().get(MidiProvider.CFG_TEMPLATE));
    }

    @Test
    void templateDecodesFaderAndButtons() {
        var id = startAndOpenOne();
        provider.setTemplate(id, "builtin");
        var d = events.all(DeviceConnectedEvent.class).getLast().descriptor();
        var faderIndex = d.analogInputs().getFirst().index();
        var playIndex = d.digitalInputs().getFirst().index();
        events.clear();

        transport.feed(0xE0, 0x7F, 0x7F);
        transport.feed(0x90, 94, 127);

        var knob = events.first(KnobRotateEvent.class);
        assertEquals(faderIndex, knob.knob());
        assertEquals(255, knob.value());
        var press = events.first(ButtonPressEvent.class);
        assertEquals(playIndex, press.button());
        assertTrue(press.pressed());
        assertTrue(events.all(DeviceConnectedEvent.class).isEmpty(), "a template device does not grow");
    }

    @Test
    void switchingTemplateReconnects() {
        var id = startAndOpenOne();
        transport.feed(0xB0, 7, 1); // learns cc7.ch0
        events.clear();

        provider.setTemplate(id, "builtin");
        assertNotNull(events.first(DeviceDisconnectedEvent.class));
        assertNotNull(events.first(DeviceConnectedEvent.class));

        provider.setTemplate(id, null);
        var learned = events.all(DeviceConnectedEvent.class).getLast().descriptor();
        assertEquals("midi", learned.deviceKindId());
        assertEquals(1, learned.analogInputs().size(), "the learned control came back");
        assertTrue(save.getDeviceSave(id).getProviderConfig().containsKey("tpl.fader"), "template indices are kept");
    }

    @Test
    void missingTemplateFallsBackToLearned() {
        var id = startAndOpenOne();
        save.getDeviceSave(id).getProviderConfig().put(MidiProvider.CFG_TEMPLATE, "gone");
        transport.removeInput("nanoKONTROL");
        provider.rescan();
        transport.addInput("nanoKONTROL", "Korg");
        events.clear();
        provider.rescan();

        assertEquals("midi", events.first(DeviceConnectedEvent.class).descriptor().deviceKindId());
    }

    @Test
    void templateIsSetByTheDetectedId() {
        startAndOpenOne();
        var detected = provider.detected().getFirst();

        provider.setTemplate(detected.id(), "builtin");

        assertEquals("builtin", provider.templateIdOf(provider.detected().getFirst().id()));
    }

    @Test
    void templateOfAPortInUseAppliesWhenItOpens() {
        transport.addInput("X-Touch One", "Behringer");
        transport.failOpens = 1;
        provider.rescan();
        var id = provider.detected().getFirst().id();

        provider.setTemplate(id, "builtin");
        events.clear();
        provider.rescan();

        assertEquals("midi-template:builtin", events.first(DeviceConnectedEvent.class).descriptor().deviceKindId());
    }

    @Test
    void templateIndicesStartAboveLearnedOnes() {
        var id = startAndOpenOne();
        transport.feed(0xB0, 7, 1);  // learned cc7 → index 0
        transport.feed(0x90, 36, 1); // learned note36 → index 0

        provider.setTemplate(id, "builtin");

        var d = events.all(DeviceConnectedEvent.class).getLast().descriptor();
        assertTrue(d.analogInputs().stream().allMatch(a -> a.index() > 0));
        assertTrue(d.digitalInputs().stream().allMatch(b -> b.index() > 0));
    }

    @Test
    void learnedIndicesStartAboveTemplateOnes() {
        var id = startAndOpenOne();
        provider.setTemplate(id, "builtin");
        var templateMax = events.all(DeviceConnectedEvent.class).getLast().descriptor().layout().items().stream()
                                .mapToInt(i -> i.index()).max().orElseThrow();
        provider.setTemplate(id, null);
        events.clear();

        transport.feed(0xB0, 9, 1);

        var learned = events.all(DeviceConnectedEvent.class).getLast().descriptor();
        assertTrue(learned.analogInputs().getFirst().index() > templateMax);
    }

    @Test
    void undoingATemplateSwitchReopensTheDevice() {
        var id = startAndOpenOne();
        provider.setTemplate(id, "builtin");
        events.clear();

        save.getDeviceSave(id).getProviderConfig().remove(MidiProvider.CFG_TEMPLATE); // what an undo restores
        provider.onSave(new SaveService.SaveEvent(save, false));

        assertEquals("midi", events.all(DeviceConnectedEvent.class).getLast().descriptor().deviceKindId());
    }

    @Test
    void choosingTheCurrentTemplateChangesNothing() {
        var id = startAndOpenOne();
        provider.setTemplate(id, "builtin");
        events.clear();

        provider.setTemplate(id, "builtin");

        assertTrue(events.all(DeviceDisconnectedEvent.class).isEmpty());
    }

    @Test
    void aTemplateSwitchIsOneSave() {
        var id = startAndOpenOne();
        saves.set(0);

        provider.setTemplate(id, "builtin");

        assertEquals(1, saves.get());
    }

    // ── feedback outputs ─────────────────────────────────────────────────────

    private FeedbackOutputs templateOutputs() {
        var id = startAndOpenOne();
        provider.setTemplate(id, "feedback");
        transport.sent.clear();
        return provider.feedbackOutputs(id).orElseThrow();
    }

    private int indexOf(FeedbackOutputs outputs, String controlId) {
        return outputs.outputs().stream().filter(o -> o.controlId().equals(controlId)).findFirst().orElseThrow().index();
    }

    private static String hex(List<byte[]> messages) {
        return messages.stream().map(java.util.HexFormat.of()::formatHex).collect(java.util.stream.Collectors.joining(" "));
    }

    @Test
    void outputsListWhatTheTemplateCanShow() {
        var outputs = templateOutputs();

        var kinds = outputs.outputs().stream().collect(java.util.stream.Collectors.toMap(FeedbackOutputs.Output::controlId, FeedbackOutputs.Output::kind));
        assertEquals(FeedbackOutputs.Kind.level, kinds.get("fader"));
        assertEquals(FeedbackOutputs.Kind.level, kinds.get("pan"));
        assertEquals(FeedbackOutputs.Kind.light, kinds.get("play"));
        assertEquals(FeedbackOutputs.Kind.text, kinds.get("strip"));
        assertFalse(kinds.containsKey("touch"));
    }

    @Test
    void levelIsSentOnceUntilItChanges() {
        var outputs = templateOutputs();
        var fader = indexOf(outputs, "fader");

        outputs.writeLevel(fader, 255);
        outputs.writeLevel(fader, 255);

        assertEquals("e07f7f", hex(transport.sent));
    }

    @Test
    void noMotorWhileTouched() {
        var outputs = templateOutputs();
        var fader = indexOf(outputs, "fader");
        transport.feed(0x90, 104, 127); // touch

        outputs.writeLevel(fader, 255);
        assertTrue(transport.sent.isEmpty());

        transport.feed(0x90, 104, 0); // release
        outputs.writeLevel(fader, 255);
        assertEquals("e07f7f", hex(transport.sent));
    }

    @Test
    void aFaderLetGoIsSentWhereTheHandLeftIt() {
        var outputs = templateOutputs();
        outputs.writeLevel(indexOf(outputs, "fader"), 0);
        transport.sent.clear();
        transport.feed(0x90, 104, 127);
        transport.feed(0xE0, 0x05, 0x40);
        transport.feed(0xE0, 0x13, 0x41);
        assertTrue(transport.sent.isEmpty(), "not while it is held");

        transport.feed(0x90, 104, 0);
        assertEquals("e01341", hex(transport.sent));

        transport.sent.clear();
        transport.feed(0x90, 104, 127);
        transport.feed(0x90, 104, 0);
        assertTrue(transport.sent.isEmpty(), "touched but not moved");
    }

    private static final String KEEP_STRIP = "901800 901900 901a00 901c00 901d00 901e00 901f00 901b7f";

    private FeedbackOutputs singleStripOutputs() {
        provider.setTemplate(startAndOpenOne(), "single-strip");
        transport.sent.clear();
        return provider.feedbackOutputs(MidiProvider.deviceIdFor("nanoKONTROL")).orElseThrow();
    }

    @Test
    void aSingleStripDeviceIsPutOnItsStripBeforeAnythingShows() {
        var outputs = singleStripOutputs();

        outputs.writeText(indexOf(outputs, "strip"), "Hi");

        assertEquals(KEEP_STRIP, hex(transport.sent.subList(0, 8)));
        assertEquals(9, transport.sent.size());
    }

    @Test
    void aSingleStripDeviceThatSelectsAnotherIsPutBack() {
        var outputs = singleStripOutputs();
        outputs.writeText(indexOf(outputs, "strip"), "Hi");
        transport.sent.clear();
        events.clear();

        transport.feed(0x90, 28, 127);
        transport.feed(0x90, 28, 0);

        assertEquals(KEEP_STRIP, hex(transport.sent));
        assertEquals(2, events.all(ButtonPressEvent.class).size(), "and the button still runs its actions");
    }

    @Test
    void aDarkSingleStripDeviceIsSelectedAgainOnceItShowsSomething() {
        var outputs = singleStripOutputs();
        outputs.writeText(indexOf(outputs, "strip"), "Hi");
        transport.sent.clear();

        outputs.blank();
        assertEquals("901b00", hex(transport.sent.subList(transport.sent.size() - 1, transport.sent.size())));
        transport.sent.clear();
        transport.feed(0x90, 28, 127);
        assertTrue(transport.sent.isEmpty(), "stays dark");

        outputs.writeText(indexOf(outputs, "strip"), "Hi");
        assertEquals(KEEP_STRIP, hex(transport.sent.subList(0, 8)));
    }

    @Test
    void ownOutputComingBackIsNotInput() {
        var outputs = templateOutputs();
        outputs.writeLevel(indexOf(outputs, "fader"), 255);
        events.clear();

        transport.feed(0xE0, 0x7F, 0x7F);

        assertTrue(events.all(KnobRotateEvent.class).isEmpty());
    }

    @Test
    void writingARelativeControlSeedsWhereItsTicksStart() {
        var outputs = templateOutputs();
        outputs.writeLevel(indexOf(outputs, "pan"), 200);
        events.clear();

        transport.feed(0xB0, 16, 1); // one tick clockwise

        assertEquals(204, events.first(KnobRotateEvent.class).value());
    }

    @Test
    void lightAndTextAreSentOnChange() {
        var outputs = templateOutputs();

        outputs.writeLight(indexOf(outputs, "play"), MidiTemplateCodec.LightState.on);
        outputs.writeLight(indexOf(outputs, "play"), MidiTemplateCodec.LightState.on);
        outputs.writeText(indexOf(outputs, "strip"), "Hi");
        outputs.writeText(indexOf(outputs, "strip"), "Hi");

        assertEquals(2, transport.sent.size());
        assertEquals("905e7f", hex(transport.sent.subList(0, 1)));
    }

    @Test
    void anEncoderBeingTurnedIsNotReseeded() {
        var outputs = templateOutputs();
        transport.feed(0xB0, 16, 1); // 0 → 4
        outputs.writeLevel(indexOf(outputs, "pan"), 200); // a level read back late
        events.clear();

        transport.feed(0xB0, 16, 1);

        assertEquals(8, events.first(KnobRotateEvent.class).value());
    }

    @Test
    void aRingReportsTheLevelItShows() {
        var outputs = templateOutputs();
        var pan = indexOf(outputs, "pan");
        events.clear();

        outputs.showLevel(pan, 128);
        outputs.showLevel(pan, 128); // unchanged: nothing new to report

        var shown = events.fired.stream().filter(com.getpcpanel.device.feedback.OutputLevelsChangedEvent.class::isInstance)
                                .map(com.getpcpanel.device.feedback.OutputLevelsChangedEvent.class::cast).toList();
        assertEquals(1, shown.size());
        assertEquals(128, shown.getFirst().levels().get(pan));
    }

    @Test
    void aLightReportsWhetherItIsLit() {
        var outputs = templateOutputs();
        var play = indexOf(outputs, "play");
        events.clear();

        outputs.writeLight(play, MidiTemplateCodec.LightState.on);
        var lit = lastShown().lights();
        outputs.writeLight(play, MidiTemplateCodec.LightState.blink);
        var blinking = lastShown().lights();
        outputs.writeLight(play, MidiTemplateCodec.LightState.off);

        assertEquals("on", lit.get(play));
        assertEquals("blink", blinking.get(play));
        assertEquals(null, lastShown().lights().get(play));
    }

    @Test
    void aTestedLightShowsInTheDrawingWhileItIsLit() {
        var outputs = templateOutputs();
        provider.testRunner = Runnable::run;
        var play = provider.templates.find("feedback").orElseThrow().controls().stream().filter(c -> c.id().equals("play")).findFirst().orElseThrow();
        var duringTest = new java.util.ArrayList<String>();
        provider.testPause = ms -> duringTest.add(lastShown().lights().get(indexOf(outputs, "play")));
        events.clear();

        provider.testOutput(MidiProvider.deviceIdFor("nanoKONTROL"), play);

        assertEquals(List.of("on"), duringTest);
        assertEquals(null, lastShown().lights().get(indexOf(outputs, "play")), "lit only while the test lights it");
    }

    private com.getpcpanel.device.feedback.OutputLevelsChangedEvent lastShown() {
        return events.fired.stream().filter(com.getpcpanel.device.feedback.OutputLevelsChangedEvent.class::isInstance)
                           .map(com.getpcpanel.device.feedback.OutputLevelsChangedEvent.class::cast).reduce((a, b) -> b).orElseThrow();
    }

    @Test
    void aMeterIsAnOutputOfItsOwn() {
        var outputs = templateOutputs();

        var meter = outputs.outputs().stream().filter(o -> o.controlId().equals("meter")).toList();
        assertEquals(List.of(FeedbackOutputs.Kind.meter), meter.stream().map(FeedbackOutputs.Output::kind).toList());
    }

    @Test
    void aMeterFollowsTheControlItsTemplateNames() {
        var outputs = templateOutputs();

        assertEquals(indexOf(outputs, "fader"), outputs.followedIndex(indexOf(outputs, "meter")));
        assertEquals(-1, outputs.followedIndex(indexOf(outputs, "fader")));
    }

    @Test
    void aMeterResendsItsLevelWhileItShowsSound() {
        var outputs = templateOutputs();
        var meter = indexOf(outputs, "meter");

        outputs.showMeter(meter, 128);
        outputs.showMeter(meter, 128); // the device lets a meter fall by itself
        outputs.showMeter(meter, 0);
        outputs.showMeter(meter, 0);

        assertEquals("d006 d006 d000", hex(transport.sent));
    }

    private static String sorted(String hex) {
        return java.util.Arrays.stream(hex.split(" ")).filter(t -> !t.isEmpty()).sorted().collect(java.util.stream.Collectors.joining(" "));
    }

    @Test
    void aVisualizerFrameShowsOnItsOutputsAndHoldsThemFromFeedback() {
        var outputs = templateOutputs();
        var pan = indexOf(outputs, "pan");
        var meter = indexOf(outputs, "meter");
        var play = indexOf(outputs, "play");

        outputs.showVisual(java.util.Map.of(pan, 255, meter, 128), java.util.Map.of(play, MidiTemplateCodec.LightState.on));
        assertEquals("905e7f b0302b d006", sorted(hex(transport.sent)));
        transport.sent.clear();

        outputs.writeLight(play, MidiTemplateCodec.LightState.off);
        outputs.showLevel(pan, 10);
        outputs.showMeter(meter, 50);
        assertEquals("", hex(transport.sent), "feedback and the audio meters leave the visualizer's outputs alone");
    }

    @Test
    void aVisualizerFrameSendsOnlyWhatChangedExceptAMeterThatShowsSound() {
        var outputs = templateOutputs();
        var pan = indexOf(outputs, "pan");
        var meter = indexOf(outputs, "meter");
        var play = indexOf(outputs, "play");
        outputs.showVisual(java.util.Map.of(pan, 255, meter, 128), java.util.Map.of(play, MidiTemplateCodec.LightState.on));
        transport.sent.clear();

        outputs.showVisual(java.util.Map.of(pan, 255, meter, 128), java.util.Map.of(play, MidiTemplateCodec.LightState.on));

        assertEquals("d006", hex(transport.sent), "a meter falls by itself, so it is sent again");
    }

    @Test
    void lettingGoDarkensWhatItHeldAndHandsItBackToFeedback() {
        var outputs = templateOutputs();
        var pan = indexOf(outputs, "pan");
        var meter = indexOf(outputs, "meter");
        var play = indexOf(outputs, "play");
        outputs.showVisual(java.util.Map.of(pan, 255, meter, 128), java.util.Map.of(play, MidiTemplateCodec.LightState.on));
        transport.sent.clear();
        events.clear();

        outputs.releaseVisual();

        assertEquals("905e00 b03020 d000", sorted(hex(transport.sent)));
        assertEquals(1, events.all(com.getpcpanel.device.feedback.FeedbackRefreshEvent.class).size());
        transport.sent.clear();
        outputs.writeLight(play, MidiTemplateCodec.LightState.on);
        assertEquals("905e7f", hex(transport.sent));
    }

    @Test
    void anOutputMissingFromTheNextFrameIsLetGo() {
        var outputs = templateOutputs();
        var pan = indexOf(outputs, "pan");
        var play = indexOf(outputs, "play");
        outputs.showVisual(java.util.Map.of(pan, 255), java.util.Map.of(play, MidiTemplateCodec.LightState.on));
        transport.sent.clear();

        outputs.showVisual(java.util.Map.of(pan, 255), java.util.Map.of());
        outputs.writeLight(play, MidiTemplateCodec.LightState.on);

        assertEquals("905e00 905e7f", hex(transport.sent));
    }

    @Test
    void aVisualizerFrameIsNotWhereAnEncoderTurnsFrom() {
        var outputs = templateOutputs();
        var pan = indexOf(outputs, "pan");
        outputs.seedLevel(pan, 100);
        outputs.showVisual(java.util.Map.of(pan, 200), java.util.Map.of());
        events.clear();

        transport.feed(0xB0, 16, 1);

        assertEquals(104, events.first(KnobRotateEvent.class).value());
    }

    @Test
    void blankingLetsGoOfTheVisualizer() {
        var outputs = templateOutputs();
        var play = indexOf(outputs, "play");
        outputs.showVisual(java.util.Map.of(), java.util.Map.of(play, MidiTemplateCodec.LightState.on));
        transport.sent.clear();

        outputs.blank();
        outputs.writeLight(play, MidiTemplateCodec.LightState.on);

        var sent = hex(transport.sent);
        assertTrue(sent.startsWith("905e00 ") && sent.endsWith(" 905e7f"), sent);
    }

    @Test
    void anOutputKnowsWhereItSitsAndWhetherItShows() {
        var outputs = templateOutputs();
        var pan = outputs.outputs().stream().filter(o -> o.controlId().equals("pan")).findFirst().orElseThrow();

        assertEquals(new com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect(20, 0, 10, 10, null), pan.rect());
        assertTrue(pan.shows());
    }

    @Test
    void aShownValueIsNotWhereAnEncoderTurnsFrom() {
        var outputs = templateOutputs();
        outputs.seedLevel(indexOf(outputs, "pan"), 100); // what the encoder sets
        outputs.showLevel(indexOf(outputs, "pan"), 200); // what its ring shows instead
        events.clear();

        transport.feed(0xB0, 16, 1);

        assertEquals(104, events.first(KnobRotateEvent.class).value());
    }

    @Test
    void aFaderSettlingNearWhereItWasSentIsNotInput() {
        var outputs = templateOutputs();
        outputs.writeLevel(indexOf(outputs, "fader"), 255);
        events.clear();

        transport.feed(0xE0, 0x7F, 0x7E); // 253

        assertTrue(events.all(KnobRotateEvent.class).isEmpty());
    }

    @Test
    void aSaveReconcilesOffTheSavingThread() {
        var id = startAndOpenOne();
        provider.setTemplate(id, "builtin");
        var queued = new ArrayList<Runnable>();
        provider.reconcileRunner = queued::add;
        save.getDeviceSave(id).getProviderConfig().remove(MidiProvider.CFG_TEMPLATE);
        events.clear();

        provider.onSave(new SaveService.SaveEvent(save, false));
        assertTrue(events.all(DeviceConnectedEvent.class).isEmpty(), "nothing reopens on the thread that saved");

        queued.forEach(Runnable::run);
        assertEquals("midi", events.all(DeviceConnectedEvent.class).getLast().descriptor().deviceKindId());
    }

    @Test
    void aDeviceRunningAnEditedTemplateReopensOnIt(@org.junit.jupiter.api.io.TempDir java.nio.file.Path userTemplates) {
        provider.templates = new com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry("midi-templates-test", userTemplates);
        var id = startAndOpenOne();
        provider.setTemplate(id, "feedback");
        var feedback = provider.templates.find("feedback").orElseThrow();
        events.clear();

        provider.templates.saveUser(new com.getpcpanel.device.provider.midi.template.MidiTemplate(feedback.formatVersion(), feedback.id(), "Edited",
                feedback.author(), feedback.description(), feedback.match(), feedback.controls(), feedback.layout(), feedback.setups()));
        provider.templatesChanged();

        assertEquals(1, events.all(DeviceConnectedEvent.class).size(), "reopened on the edited template");
    }

    @Test
    void aPortThatWasNotAddedStaysClosed() {
        transport.onAdd = port -> {
        };
        transport.addInput("nanoKONTROL", "Korg");
        provider.start();

        assertTrue(events.all(DeviceConnectedEvent.class).isEmpty(), "another program can use it");
        assertFalse(provider.detected().getFirst().connected());
        assertNull(save.getDeviceSave(MidiProvider.deviceIdFor("nanoKONTROL")), "nothing is saved for it");
    }

    @Test
    void addingWithoutATemplateMakesAnEmptyOneNamedAfterTheDevice(@org.junit.jupiter.api.io.TempDir java.nio.file.Path userTemplates) {
        provider.templates = new com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry("midi-templates-test", userTemplates);
        transport.onAdd = port -> {
        };
        transport.addInput("nanoKONTROL", "Korg");
        var id = MidiProvider.deviceIdFor("nanoKONTROL");

        var templateId = provider.add(id, null, true);

        var template = provider.templates.find(templateId).orElseThrow();
        assertEquals("nanoKONTROL", template.name());
        assertTrue(template.controls().isEmpty());
        assertEquals(templateId, provider.templateIdOf(id));
        assertTrue(provider.statuses().get(id).learning());
        assertEquals("midi-template:" + templateId, events.all(DeviceConnectedEvent.class).getLast().descriptor().deviceKindId());
    }

    @Test
    void changingToANewTemplateGivesTheDeviceAnEmptyOne(@org.junit.jupiter.api.io.TempDir java.nio.file.Path userTemplates) {
        provider.templates = new com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry("midi-templates-test", userTemplates);
        transport.addInput("nanoKONTROL", "Korg");
        var id = MidiProvider.deviceIdFor("nanoKONTROL");
        var first = provider.add(id, null, false);

        var templateId = provider.newTemplate(id);

        assertNotEquals(first, templateId);
        assertTrue(provider.templates.find(templateId).orElseThrow().controls().isEmpty());
        assertEquals(templateId, provider.templateIdOf(id));
    }

    @Test
    void aControlUsedWhileLearningIsAddedToTheTemplate(@org.junit.jupiter.api.io.TempDir java.nio.file.Path userTemplates) {
        provider.templates = new com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry("midi-templates-test", userTemplates);
        transport.addInput("nanoKONTROL", "Korg");
        var id = MidiProvider.deviceIdFor("nanoKONTROL");
        var templateId = provider.add(id, null, true);

        transport.feed(0xB0, 7, 40);
        transport.feed(0x90, 36, 127);

        var controls = provider.templates.find(templateId).orElseThrow().controls();
        assertEquals(List.of("cc-7", "note-36"), controls.stream().map(c -> c.id()).toList());
        assertEquals("CC 7", controls.getFirst().label());
        assertEquals(MidiTemplate.ControlKind.knob, controls.getFirst().kind());
        assertEquals(MidiTemplate.ControlKind.button, controls.get(1).kind());
        assertEquals(2, events.all(DeviceConnectedEvent.class).getLast().descriptor().layout().items().size(), "the drawing shows both");

        transport.feed(0xB0, 7, 41);
        assertEquals(1, events.all(KnobRotateEvent.class).size(), "a learned control runs its actions");
    }

    @Test
    void learningOffLeavesTheTemplateAsItIs(@org.junit.jupiter.api.io.TempDir java.nio.file.Path userTemplates) {
        provider.templates = new com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry("midi-templates-test", userTemplates);
        transport.addInput("nanoKONTROL", "Korg");
        var id = MidiProvider.deviceIdFor("nanoKONTROL");
        var templateId = provider.add(id, null, false);

        transport.feed(0xB0, 7, 40);

        assertTrue(provider.templates.find(templateId).orElseThrow().controls().isEmpty());
        assertFalse(provider.statuses().get(id).learning());
    }

    @Test
    void learningOnABuiltInTemplateMovesTheDeviceToACopy(@org.junit.jupiter.api.io.TempDir java.nio.file.Path userTemplates) {
        provider.templates = new com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry("midi-templates-test", userTemplates);
        transport.addInput("nanoKONTROL", "Korg");
        var id = MidiProvider.deviceIdFor("nanoKONTROL");
        provider.add(id, "builtin", true);

        transport.feed(0xB0, 7, 40);

        var copy = provider.templateIdOf(id);
        assertNotEquals("builtin", copy);
        assertEquals("Built-in device copy", provider.templates.find(copy).orElseThrow().name());
        assertEquals(3, provider.templates.find(copy).orElseThrow().controls().size());
        assertEquals(2, provider.templates.find("builtin").orElseThrow().controls().size(), "the built-in stays as it is");
    }

    @Test
    void aCcButtonThatTurnsOutToBeAKnobBecomesOne(@org.junit.jupiter.api.io.TempDir java.nio.file.Path userTemplates) {
        provider.templates = new com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry("midi-templates-test", userTemplates);
        transport.addInput("nanoKONTROL", "Korg");
        var id = MidiProvider.deviceIdFor("nanoKONTROL");
        var templateId = provider.add(id, null, true);

        transport.feed(0xB0, 7, 127);
        assertEquals(MidiTemplate.ControlKind.button, provider.templates.find(templateId).orElseThrow().controls().getFirst().kind());
        transport.feed(0xB0, 7, 90);
        transport.feed(0xB0, 7, 80);

        assertEquals(MidiTemplate.ControlKind.knob, provider.templates.find(templateId).orElseThrow().controls().getFirst().kind());
    }

    @Test
    void aDisconnectedDeviceStaysClosedUntilConnected() {
        var id = startAndOpenOne();
        events.clear();

        provider.setConnected(id, false);
        provider.rescan();

        assertNotNull(events.first(DeviceDisconnectedEvent.class));
        assertTrue(events.all(DeviceConnectedEvent.class).isEmpty(), "it stays closed");
        assertTrue(provider.statuses().get(id).disconnected());

        provider.setConnected(id, true);
        assertNotNull(events.first(DeviceConnectedEvent.class));
    }

    @Test
    void aRemovedDeviceIsClosedAndForgotten() {
        var id = startAndOpenOne();
        events.clear();
        transport.onAdd = port -> {
        };

        provider.remove(id);
        provider.rescan();

        assertNotNull(events.first(DeviceDisconnectedEvent.class));
        assertNull(save.getDeviceSave(id));
        assertTrue(events.all(DeviceConnectedEvent.class).isEmpty());
    }

    @Test
    void aDeviceWhoseTemplateIsDeletedGetsAnEmptyOne(@org.junit.jupiter.api.io.TempDir java.nio.file.Path userTemplates) {
        provider.templates = new com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry("midi-templates-test", userTemplates);
        transport.addInput("nanoKONTROL", "Korg");
        var id = MidiProvider.deviceIdFor("nanoKONTROL");
        var templateId = provider.add(id, null, false);
        assertEquals(List.of("nanoKONTROL"), provider.devicesUsing(templateId));

        provider.templates.deleteUser(templateId);
        provider.templateGone(templateId);

        var now = provider.templateIdOf(id);
        assertNotEquals(templateId, now);
        assertTrue(provider.templates.find(now).orElseThrow().controls().isEmpty());
    }

    @Test
    void learningFromADeviceThatWasNotAddedOpensItForAsLongAsItLasts() throws Exception {
        transport.onAdd = port -> {
        };
        transport.addInput("nanoKONTROL", "Korg");
        var seen = new ArrayList<MidiTransport.MidiMessage>();

        var handle = provider.learn(MidiProvider.deviceIdFor("nanoKONTROL"), seen::add).orElseThrow();
        transport.feed(0xB0, 7, 10);
        handle.close();

        assertEquals(1, seen.size());
        assertTrue(events.all(DeviceConnectedEvent.class).isEmpty(), "it is not added by it");
    }

    @Test
    void renamingAControlKeepsItsIndex() {
        var id = startAndOpenOne();
        provider.setTemplate(id, "feedback");
        var config = provider.saveService.get().getDeviceSave(id).getProviderConfig();
        var index = config.get(MidiProvider.CFG_TEMPLATE_INDEX + "play");

        provider.renameControls("feedback", java.util.Map.of("play", "start"));

        config = provider.saveService.get().getDeviceSave(id).getProviderConfig();
        assertEquals(index, config.get(MidiProvider.CFG_TEMPLATE_INDEX + "start"));
        org.junit.jupiter.api.Assertions.assertFalse(config.containsKey(MidiProvider.CFG_TEMPLATE_INDEX + "play"));
    }

    @Test
    void learningSeesWhatTheDeviceSends() throws Exception {
        var id = startAndOpenOne();
        var seen = new java.util.ArrayList<MidiTransport.MidiMessage>();

        var session = provider.learn(id, seen::add).orElseThrow();
        transport.feed(0xB0, 7, 10);
        session.close();
        transport.feed(0xB0, 7, 11);

        assertEquals(List.of(new MidiTransport.MidiMessage(0xB0, 7, 10)), seen);
    }

    @Test
    void whileLearningTheDeviceRunsNoActions() throws Exception {
        var id = startAndOpenOne();
        var session = provider.learn(id, m -> { }).orElseThrow();
        events.clear();

        transport.feed(0xB0, 7, 10);
        assertTrue(events.all(KnobRotateEvent.class).isEmpty());

        session.close();
        transport.feed(0xB0, 7, 11);
        assertEquals(1, events.all(KnobRotateEvent.class).size());
    }

    @Test
    void aMessageThatEndsAnIdleLearnSessionStillRunsItsAction() throws Exception {
        var id = startAndOpenOne();
        var session = new java.util.concurrent.atomic.AtomicReference<AutoCloseable>();
        session.set(provider.learn(id, m -> {
            try {
                session.get().close(); // the builder went away: the session ends on the next message
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).orElseThrow());
        events.clear();

        transport.feed(0xB0, 7, 10);

        assertEquals(1, events.all(KnobRotateEvent.class).size());
    }

    @Test
    void learningGoesOnWhenTheDeviceReopens() throws Exception {
        var id = startAndOpenOne();
        var seen = new java.util.ArrayList<MidiTransport.MidiMessage>();
        provider.learn(id, seen::add).orElseThrow();

        provider.setTemplate(id, "feedback"); // reopens the device
        transport.feed(0x90, 94, 127);

        assertEquals(1, seen.size());
    }

    @Test
    void afterATestTheDeviceShowsItsStateAgain() {
        var outputs = templateOutputs();
        provider.testRunner = Runnable::run;
        provider.testPause = ms -> { };
        var play = provider.templates.find("feedback").orElseThrow().controls().stream().filter(c -> c.id().equals("play")).findFirst().orElseThrow();
        outputs.writeLight(indexOf(outputs, "play"), MidiTemplateCodec.LightState.on);

        provider.testOutput(MidiProvider.deviceIdFor("nanoKONTROL"), play); // ends with the light off
        transport.sent.clear();
        outputs.writeLight(indexOf(outputs, "play"), MidiTemplateCodec.LightState.on);

        assertEquals("905e7f", hex(transport.sent), "the light is lit again, not left as the test left it");
    }

    @Test
    void aTestedMeterSweepsUpToFullAndFallsSilent() {
        var outputs = templateOutputs();
        provider.testRunner = Runnable::run;
        var meter = provider.templates.find("feedback").orElseThrow().controls().stream().filter(c -> c.id().equals("meter")).findFirst().orElseThrow();
        provider.testPause = ms -> outputs.showMeter(indexOf(outputs, "meter"), 200); // the audio thread, mid-test

        provider.testOutput(MidiProvider.deviceIdFor("nanoKONTROL"), meter);

        var sent = hex(transport.sent);
        assertTrue(sent.contains("d00c d00e"), "full, with the clip light: " + sent);
        assertTrue(sent.endsWith("d00f d000"), "then silent: " + sent);
        assertEquals(12 + 3, transport.sent.size(), "twelve steps, the clip light on and off, silence; the audio thread leaves it alone: " + sent);
    }

    @Test
    void aTestHoldsItsControlUntilItEnds() {
        var outputs = templateOutputs();
        provider.testRunner = Runnable::run;
        var play = provider.templates.find("feedback").orElseThrow().controls().stream().filter(c -> c.id().equals("play")).findFirst().orElseThrow();
        var duringTest = new java.util.ArrayList<String>();
        provider.testPause = ms -> {
            transport.sent.clear();
            outputs.writeLight(indexOf(outputs, "play"), MidiTemplateCodec.LightState.off); // a feedback refresh mid-test
            duringTest.add(hex(transport.sent));
        };
        events.clear();

        provider.testOutput(MidiProvider.deviceIdFor("nanoKONTROL"), play);

        assertEquals(List.of(""), duringTest, "the refresh leaves the sample showing");
        assertEquals(1, events.all(com.getpcpanel.device.feedback.FeedbackRefreshEvent.class).size(), "then the device shows its state again");
    }

    @Test
    void aBrokenOutputIsNotTried() {
        var id = startAndOpenOne();
        var broken = new com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl("x", com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind.display, null, null,
                List.of(new com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputBinding(com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputRecipe.sysex, null, null, null, null, null, null, null, null, null, null)),
                new com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect(0, 0, 1, 1, null));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> provider.testOutput(id, broken));
    }

    @Test
    void testingAnOutputSendsASample() {
        var id = startAndOpenOne();
        provider.testRunner = Runnable::run;
        provider.testPause = ms -> { };
        transport.sent.clear();
        var button = new com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl("b", com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind.button, null,
                new com.getpcpanel.device.provider.midi.template.MidiTemplate.InputBinding(com.getpcpanel.device.provider.midi.template.MidiTemplate.InputType.note, 0, 94, null, null),
                List.of(new com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputBinding(com.getpcpanel.device.provider.midi.template.MidiTemplate.OutputRecipe.noteLed,
                        null, null, null, null, null, null, null, null, null, null)),
                new com.getpcpanel.device.provider.midi.template.MidiTemplate.Rect(0, 0, 1, 1, null));

        assertTrue(provider.testOutput(id, button));
        assertEquals("905e7f 905e00", hex(transport.sent));
        assertFalse(provider.testOutput("midi:nobody", button));
    }

    @Test
    void aFailingObserverDoesNotCloseATemplateDevice() {
        var id = startAndOpenOne();
        provider.setTemplate(id, "feedback");
        events.failInput = true;
        events.clear();

        transport.feed(0x90, 94, 127);
        events.failInput = false;
        transport.feed(0x90, 94, 0);

        assertEquals(2, events.all(ButtonPressEvent.class).size(), "both presses arrive: the device stayed open");
        assertTrue(events.all(DeviceDisconnectedEvent.class).isEmpty());
    }

    @Test
    void noOutputsForALearnedDevice() {
        var id = startAndOpenOne();

        assertTrue(provider.feedbackOutputs(id).isEmpty());
    }

    @Test
    void unknownTemplateIsRefused() {
        var id = startAndOpenOne();

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> provider.setTemplate(id, "nope"));
    }

    // ── Fakes ────────────────────────────────────────────────────────────────

    /** An in-memory MIDI transport: captures the consumers so the test can feed canned messages. */
    private static final class FakeMidiTransport implements MidiTransport {
        private final List<MidiPortInfo> ports = new ArrayList<>();
        private MidiListener listener;
        boolean failListing;
        int failOpens;

        /** Called with each port plugged in. */
        java.util.function.Consumer<String> onAdd = id -> {
        };

        void addInput(String id, String vendor) {
            ports.add(new MidiPortInfo(id, id, true, false));
            onAdd.accept(id);
        }

        void removeInput(String id) {
            ports.removeIf(i -> i.id().equals(id));
        }

        @Override
        public List<MidiPortInfo> listPorts() {
            if (failListing) {
                throw new RuntimeException("MIDI backend unavailable");
            }
            return new ArrayList<>(ports);
        }

        @Override
        public MidiConnection open(String id, MidiListener listener) {
            if (failOpens > 0) {
                failOpens--;
                throw new IllegalStateException("in use by another program");
            }
            this.listener = listener;
            return new FakeConnection(id, sent);
        }

        /** As the platform transports' input loops do: a listener that throws is told of it through onError. */
        void feed(int status, int data1, int data2) {
            if (listener != null) {
                try {
                    listener.onShort(new MidiMessage(status, data1, data2));
                } catch (RuntimeException e) {
                    listener.onError(e);
                }
            }
        }

        void fail(Throwable t) {
            if (listener != null) {
                listener.onError(t);
            }
        }

        void resetConnection() {
            listener = null;
        }

        /** Everything sent to any open connection, short messages as their three bytes. */
        final List<byte[]> sent = new java.util.concurrent.CopyOnWriteArrayList<>();

        private static final class FakeConnection implements MidiConnection {
            private final String id;
            private final List<byte[]> sent;
            private boolean open = true;

            private FakeConnection(String id, List<byte[]> sent) {
                this.id = id;
                this.sent = sent;
            }

            @Override public String deviceId() { return id; }
            @Override public boolean isOpen() { return open; }
            @Override public boolean canSend() { return open; }
            @Override public void send(MidiMessage m) { sent.add(MidiByteParser.encode(m)); }
            @Override public void sendSysex(byte[] data) { sent.add(data.clone()); }
            @Override public void close() { open = false; }
        }
    }

    /** A fake CDI Event that records everything fired, so tests can assert on emitted events. */
    private static final class RecordingEvent implements Event<Object> {
        private final List<Object> fired = new ArrayList<>();

        /** Makes input events throw, as a failing observer would. */
        boolean failInput;

        @Override
        public void fire(Object event) {
            fired.add(event);
            if (failInput && (event instanceof KnobRotateEvent || event instanceof ButtonPressEvent)) {
                throw new IllegalStateException("observer failed");
            }
        }
        @Override public <U> CompletionStage<U> fireAsync(U event) { fired.add(event); return null; }
        @Override public <U> CompletionStage<U> fireAsync(U event, jakarta.enterprise.event.NotificationOptions options) { fired.add(event); return null; }
        @Override public Event<Object> select(Annotation... qualifiers) { return this; }
        @Override public <U> Event<U> select(Class<U> subtype, Annotation... qualifiers) { throw new UnsupportedOperationException(); }
        @Override public <U> Event<U> select(TypeLiteral<U> subtype, Annotation... qualifiers) { throw new UnsupportedOperationException(); }

        void clear() { fired.clear(); }

        @SuppressWarnings("unchecked")
        <T> List<T> all(Class<T> type) {
            var out = new ArrayList<T>();
            for (var e : fired) {
                if (type.isInstance(e)) {
                    out.add((T) e);
                }
            }
            return out;
        }

        <T> T first(Class<T> type) {
            var all = all(type);
            return all.isEmpty() ? null : all.get(0);
        }

        <T> T last(Class<T> type) {
            var all = all(type);
            return all.isEmpty() ? null : all.get(all.size() - 1);
        }
    }
}
