package com.getpcpanel.device.provider.midi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;

import com.getpcpanel.alerts.AlertService;
import com.getpcpanel.device.VirtualDevices;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.DiscoveryMode;
import com.getpcpanel.device.feedback.ControlPositionEvent;
import com.getpcpanel.device.feedback.FeedbackOutputs;
import com.getpcpanel.device.feedback.ControlFace;
import com.getpcpanel.device.feedback.OutputLevelsChangedEvent;
import com.getpcpanel.device.feedback.ShownText;
import com.getpcpanel.device.feedback.DeviceOnScreenEvent;
import com.getpcpanel.device.feedback.FeedbackRefreshEvent;
import com.getpcpanel.device.feedback.UiOpenEvent;
import com.getpcpanel.device.provider.DeviceProvider;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiConnection;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiListener;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiPortInfo;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.midi.template.MidiTemplateValidator;
import com.getpcpanel.device.provider.midi.template.TemplateDescriptorFactory;
import com.getpcpanel.device.provider.midi.template.TemplateLearning;
import com.getpcpanel.device.provider.midi.virtual.VirtualTemplate;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.shortcuts.VirtualDeviceShortcuts;
import com.getpcpanel.util.concurrent.AppThreads;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.EntryStream;
import one.util.streamex.StreamEx;

/**
 * The MIDI {@link DeviceProvider}: an auto-discovered controller whose faders/knobs (CONTROL_CHANGE)
 * drive analog actions and whose pads (NOTE_ON/NOTE_OFF) act as buttons, through the existing command
 * layer. A MIDI device is a lightless {@code GenericDevice} (MIDI output is Phase 6).
 *
 * <p>Discovery is {@code AUTO}: {@link #start()} (and {@link #rescan()}) enumerate MIDI input devices
 * via the {@link MidiTransport} and open each one that was added ({@link #add}) and not disconnected by hand, so a device
 * the app was not asked to use stays free for other programs. Every device runs a template ({@link TemplateLearning} makes
 * an empty one); its controls are added in the template editor, and a message no control of the template sends does
 * nothing. A device saved by a version without templates (its controls learned as they were used, {@code cc7.ch0} → index)
 * gets a template of those controls once ({@link #adoptLearned}). Each message the template decodes fires the same
 * {@code KnobRotateEvent}/{@code ButtonPressEvent} the {@code InputInterpreter} consumes, so a MIDI control is handled
 * exactly like a PCPanel control.
 *
 * <p>A virtual device ({@link VirtualDevices}) is a device of this provider without a port: it runs a template too, by the
 * kinds of its controls ({@link VirtualTemplate}), is open for as long as it is in the save, sends nothing anywhere, and
 * takes its input from the mouse ({@link #virtualDevice}).
 *
 * <p>All decoding lives in {@link MidiProtocol}; the MIDI subsystem is behind the mockable
 * {@link MidiTransport} so this provider is unit-tested with a fake transport and canned messages.
 * Resilient by construction: a bad message never kills the receiver, and a broken MIDI backend (an
 * empty device list / a failed open in a native image) degrades to "no MIDI devices" without
 * affecting PCPanel/Deej or startup.
 */
@Log4j2
@ApplicationScoped
public class MidiProvider implements DeviceProvider {
    public static final String PROVIDER_ID = "midi";
    /** providerConfig key holding the name of the MIDI device's port. */
    public static final String CFG_NAME = "midi.name";
    /** providerConfig key holding the id of the template the device runs from; absent only in a save from before templates. */
    public static final String CFG_TEMPLATE = "midi.template";
    /** providerConfig key prefix of a template control's index ({@code tpl.<control id>}). */
    public static final String CFG_TEMPLATE_INDEX = "tpl.";
    /** providerConfig key, "true" for a device let go of by hand: it stays closed, also after a restart, until connected again. */
    public static final String CFG_DISCONNECTED = "midi.disconnected";
    /** providerConfig key prefix, "true" for a meter that shows one steady light instead of a bar ({@code oneLight.<control id>}). */
    public static final String CFG_ONE_LIGHT = "oneLight.";

    /** How long after a fader moves, or after its position is sent, a matching report counts as the hand or the echo. */
    static final long ECHO_WINDOW_NANOS = 300_000_000L;
    /** How often the drawing hears of a meter's level. */
    static final long METER_UI_NANOS = 100_000_000L;
    /** The steps an output test fills a meter in, 100 ms apart. */
    private static final int METER_TEST_STEPS = 12;

    @Inject MidiTransport transport;
    /** Monotonic nanoseconds; tests replace it. */
    LongSupplier clock = System::nanoTime;
    /** Starts what fills the meters of a device that lights one LED at a time ({@link MeterScan}). */
    Consumer<Runnable> meterScanRunner = task -> AppThreads.named("midi-meters", true, task).start();
    /** How far a motor fader may settle from the position it was sent and still be that position reported back. */
    static final int SETTLE_TOLERANCE = 2;
    /**
     * Where a save's reconcile runs: off the saving thread, which holds the save service's lock while this provider
     * holds its own lock around a save.
     */
    /** Plays the samples of an output test, which pause between their steps. */
    Executor testRunner = idleExecutor("midi-output-test");
    LongConsumer testPause = ms -> {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    };

    Executor reconcileRunner = idleExecutor("midi-reconcile");
    /** One thread that runs tasks in order and ends after a while without work, so an idle app holds none. */
    private static Executor idleExecutor(String name) {
        var executor = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
            var thread = new Thread(r, name);
            thread.setDaemon(true);
            return thread;
        });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    @Inject MidiTemplateRegistry templates;
    @Inject SaveService saveService;
    @Inject Event<Object> eventBus;

    private final Map<String, MidiDevice> devices = new ConcurrentHashMap<>();
    /** Template builders learning from a device, by device id. */
    private final Map<String, Consumer<MidiMessage>> learners = new ConcurrentHashMap<>();
    /** Why a present port did not open (another program holds it…), by MIDI id; cleared when it opens. */
    private final Map<String, String> openProblems = new ConcurrentHashMap<>();
    /** Ports whose open failure was logged at WARN; later failures of the same port log at DEBUG. */
    private final Set<String> warnedOpenFailures = ConcurrentHashMap.newKeySet();
    /** Whether anybody can see a virtual device: only then is what it shows kept up to date. */
    private volatile boolean uiOpen;
    /** The virtual device that shows above the other windows. */
    @Nullable private volatile String onScreen;

    @Override
    public String id() {
        return PROVIDER_ID;
    }

    @Override
    public DiscoveryMode discoveryMode() {
        return DiscoveryMode.AUTO;
    }

    @Override
    public void start() {
        try {
            adoptAllLearned();
        } catch (RuntimeException e) {
            log.warn("Could not make templates of the learned MIDI devices: {}", e.getMessage());
        }
        // MIDI is best-effort: a broken backend must never crash startup or the other providers.
        try {
            rescan();
        } catch (Throwable t) {
            log.warn("MIDI provider start failed (MIDI unavailable): {}", t.getMessage());
        }
    }

    @Override
    public void stop() {
        StreamEx.ofValues(devices).forEach(MidiDevice::close);
        devices.clear();
    }

    /** A stable device id for a MIDI device, used as the persistence + event key. */
    public static String deviceIdFor(String midiId) {
        return PROVIDER_ID + ":" + midiId;
    }

    public List<MidiPortInfo> listInputs() {
        try {
            return StreamEx.of(transport.listPorts()).filter(MidiPortInfo::input).toList();
        } catch (Throwable t) {
            log.warn("MIDI unavailable (cannot list inputs): {}", t.getMessage());
            return List.of();
        }
    }

    /** Lists detected MIDI inputs with their connected state (for the REST visibility endpoint). */
    public List<DetectedMidi> detected() {
        var connectedIds = new HashSet<String>();
        StreamEx.ofValues(devices).forEach(d -> connectedIds.add(d.midiId));
        return StreamEx.of(listInputs())
                       .map(i -> new DetectedMidi(deviceIdFor(i.id()), i.name(), connectedIds.contains(i.id()), openProblems.get(i.id())))
                       .toList();
    }

    int openFailuresWarned() {
        return warnedOpenFailures.size();
    }

    /** A detected MIDI input device for the REST listing; {@code problem} says why it did not open. */
    public record DetectedMidi(String id, String name, boolean connected, @Nullable String problem) {
    }

    /** Polls for MIDI hot-plug/unplug: AUTO discovery is a periodic enumerate-and-reconcile, the same on every OS's
     *  MIDI API. Guarded so a broken MIDI backend never escapes onto the scheduler. */
    @Scheduled(every = "5s")
    void periodicRescan() {
        try {
            rescan();
        } catch (Throwable t) {
            log.debug("MIDI periodic rescan failed: {}", t.getMessage());
        }
    }

    /**
     * Enumerates MIDI inputs and reconciles the connected set against them: opens any input not already
     * connected (also reconnecting persisted devices so their template indices + bound profile survive a
     * restart), and disconnects any device that has disappeared (unplugged) so the UI updates and a
     * re-plug reopens it. Idempotent and safe to call periodically.
     */
    public synchronized void rescan() {
        openVirtual(); // they need no MIDI, so also without it
        List<MidiPortInfo> inputs;
        try {
            inputs = StreamEx.of(transport.listPorts()).filter(MidiPortInfo::input).toList();
        } catch (Throwable t) {
            // Couldn't enumerate (MIDI unavailable, or a transient backend error): do nothing. Crucially,
            // do NOT reconcile here — treating an errored empty list as "everything unplugged" would
            // spuriously disconnect healthy devices.
            log.warn("MIDI unavailable (cannot list inputs): {}", t.getMessage());
            return;
        }
        var present = new HashSet<String>();
        for (var info : inputs) {
            present.add(info.id());
            var deviceId = deviceIdFor(info.id());
            if (devices.containsKey(deviceId) || !wanted(deviceId, info.name())) {
                continue;
            }
            try {
                connect(info.id(), info.name());
                openProblems.remove(info.id());
                warnedOpenFailures.remove(info.id());
            } catch (Throwable t) {
                openProblems.put(info.id(), String.valueOf(t.getMessage()));
                if (warnedOpenFailures.add(info.id())) {
                    log.warn("Unable to open MIDI device {}: {}", info.name(), t.getMessage());
                } else {
                    log.debug("Unable to open MIDI device {}: {}", info.name(), t.getMessage());
                }
            }
        }
        openProblems.keySet().retainAll(present);
        warnedOpenFailures.retainAll(present);
        // Reconcile: any connected device no longer enumerated was unplugged — close it (fires the
        // disconnect) and drop it so detected() stops reporting it connected and a re-plug reopens it.
        for (var entry : new ArrayList<>(devices.entrySet())) {
            if (!entry.getValue().virtual && !present.contains(entry.getValue().midiId)) {
                log.info("MIDI device {} disappeared; disconnecting", entry.getValue().name);
                entry.getValue().close();
                devices.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    /** Opens every virtual device of the save that isn't open yet. */
    private void openVirtual() {
        var save = saveService.get();
        if (save == null) {
            return;
        }
        for (var entry : List.copyOf(save.getDevices().entrySet())) {
            var deviceId = entry.getKey();
            if (!VirtualDevices.isVirtual(deviceId) || devices.containsKey(deviceId)) {
                continue;
            }
            var cfg = entry.getValue().getProviderConfig();
            var name = StringUtils.defaultIfBlank(cfg == null ? null : cfg.get(CFG_NAME), entry.getValue().getDisplayName());
            try {
                connect(deviceId.substring(PROVIDER_ID.length() + 1), name);
            } catch (RuntimeException e) {
                log.warn("Unable to open virtual device {}: {}", name, e.getMessage());
            }
        }
    }

    /**
     * Adds a virtual device named {@code name} that runs template {@code templateId}, or a new, empty one when null.
     * Several can run the same template. Returns the device's id.
     */
    public synchronized String addVirtual(@Nullable String name, @Nullable String templateId) {
        var template = templateId == null ? null
                : templates.find(templateId).orElseThrow(() -> new IllegalArgumentException("No MIDI template " + templateId));
        var deviceId = VirtualDevices.ID_PREFIX + UUID.randomUUID();
        var called = StringUtils.defaultIfBlank(name, template == null ? "Virtual device" : template.name()).trim();
        store(deviceId, template == null ? templates.saveUser(emptyTemplate(deviceId, called)) : template, cfg -> {
        }, called);
        openVirtual();
        return deviceId;
    }

    /** A new, empty template for device {@code deviceId}: suggested for the MIDI port it is named after, which a virtual device has none of. */
    private static MidiTemplate emptyTemplate(String deviceId, String name) {
        var empty = TemplateLearning.empty(name);
        return !VirtualDevices.isVirtual(deviceId) ? empty
                : new MidiTemplate(empty.formatVersion(), empty.id(), empty.name(), null, null, null, List.of(), empty.layout(), null);
    }

    /** The open virtual device {@code deviceId}, to be used with the mouse. */
    public Optional<VirtualControls> virtualDevice(String deviceId) {
        return Optional.ofNullable(devices.get(deviceId)).filter(d -> d.virtual).map(d -> d);
    }

    void onUiOpen(@Observes UiOpenEvent event) {
        uiOpen = event.open();
        if (uiOpen) { // what it shows may have changed while nobody looked
            StreamEx.ofValues(devices).filter(d -> d.virtual).forEach(d -> eventBus.fire(new FeedbackRefreshEvent(d.deviceId)));
        }
    }

    void onDeviceOnScreen(@Observes DeviceOnScreenEvent event) {
        onScreen = event.serial();
        if (event.serial() != null && !uiOpen) {
            eventBus.fire(new FeedbackRefreshEvent(event.serial()));
        }
    }

    /** Whether port {@code name} is a device that was added and not disconnected by hand. */
    private boolean wanted(String deviceId, String name) {
        adoptLegacySave(deviceId, name);
        var cfg = persistedConfigFor(deviceId);
        var save = saveService.get();
        return save != null && save.getDeviceSave(deviceId) != null && (cfg == null || !"true".equals(cfg.get(CFG_DISCONNECTED)));
    }

    private void connect(String midiId, String name) {
        var deviceId = deviceIdFor(midiId);
        adoptLegacySave(deviceId, name);
        var template = templateFor(name, persistedConfigFor(deviceId));
        if (template == null) {
            template = templateInPlace(deviceId, name);
        }
        var device = new MidiDevice(deviceId, midiId, name, template);
        devices.put(deviceId, device);
        try {
            device.open();
        } catch (RuntimeException e) {
            devices.remove(deviceId, device);
            throw e;
        }
    }

    @Nullable
    private MidiTemplate templateFor(String name, @Nullable Map<String, String> persisted) {
        var templateId = persisted == null ? null : persisted.get(CFG_TEMPLATE);
        if (templateId == null) {
            return null;
        }
        var template = templates.find(templateId).orElse(null);
        if (template == null) {
            log.warn("MIDI device {} uses template {}, which is not installed", name, templateId);
        }
        return template;
    }

    /**
     * The template for device {@code deviceId} that has none it can run: one of the controls it learned in a save from
     * before templates, or a new, empty one when its template is gone.
     */
    private MidiTemplate templateInPlace(String deviceId, String name) {
        var save = saveService.get();
        var ds = save == null ? null : save.getDeviceSave(deviceId);
        if (ds != null && (ds.getProviderConfig() == null || !ds.getProviderConfig().containsKey(CFG_TEMPLATE))) {
            return adoptLearned(deviceId, ds);
        }
        var empty = templates.saveUser(emptyTemplate(deviceId, name));
        if (ds != null) {
            store(deviceId, empty, cfg -> {
            });
        }
        return empty;
    }

    /** Gives every MIDI device of a save from before templates a template of the controls it learned. */
    private synchronized void adoptAllLearned() {
        var save = saveService.get();
        if (save == null) {
            return;
        }
        for (var entry : List.copyOf(save.getDevices().entrySet())) {
            var ds = entry.getValue();
            var midi = PROVIDER_ID.equals(ds.getProviderId()) || entry.getKey().startsWith(PROVIDER_ID + ":");
            if (midi && (ds.getProviderConfig() == null || !ds.getProviderConfig().containsKey(CFG_TEMPLATE))) {
                adoptLearned(entry.getKey(), ds);
            }
        }
    }

    /**
     * Makes a template of the controls device {@code deviceId} learned as they were used, before templates: each CC a
     * knob and each note a button, named as they were, so they keep their actions. A CC keeps its index. The notes counted
     * from 0 apart from the CCs, so they are numbered after every CC, and their actions move along in every profile; where a
     * CC had the same index, what is not a press (its banks, its OSC binding) stays with the CC. Actions of other controls
     * that name a control keep its index: they name a dial or its banks, which stay. A device that learned nothing gets an
     * empty template. Stored in one save.
     */
    MidiTemplate adoptLearned(String deviceId, DeviceSave ds) {
        var cfg = ds.getProviderConfig() == null ? Map.<String, String>of() : ds.getProviderConfig();
        var name = StringUtils.defaultIfBlank(cfg.get(CFG_NAME), ds.getDisplayName());
        var ccs = new java.util.TreeMap<Integer, String>();
        var notes = new java.util.TreeMap<Integer, String>();
        var base = 0;
        for (var e : cfg.entrySet()) {
            var idx = NumberUtils.toInt(e.getValue() == null ? "" : e.getValue().trim(), -1);
            if (idx < 0) {
                continue;
            }
            var m = LEARNED_ID.matcher(e.getKey());
            if (m.matches() && m.group(1).equals("cc")) {
                ccs.put(idx, e.getKey());
                base = Math.max(base, idx + 1);
            } else if (m.matches()) {
                notes.put(idx, e.getKey());
            } else if (e.getKey().startsWith(CFG_TEMPLATE_INDEX)) {
                base = Math.max(base, idx + 1); // a template's control of before keeps its profile slot
            }
        }
        var template = TemplateLearning.empty(name);
        var indices = new LinkedHashMap<String, Integer>();
        for (var cc : ccs.entrySet()) {
            template = TemplateLearning.add(template, MidiTemplate.ControlKind.knob, learnedBinding(cc.getValue()), ccLabel(cc.getValue()));
            indices.put(template.controls().getLast().id(), cc.getKey());
        }
        var moved = new LinkedHashMap<Integer, Integer>();
        for (var note : notes.entrySet()) {
            template = TemplateLearning.add(template, MidiTemplate.ControlKind.button, learnedBinding(note.getValue()), noteLabel(note.getValue()));
            var to = base + moved.size();
            moved.put(note.getKey(), to);
            indices.put(template.controls().getLast().id(), to);
        }
        var alone = EntryStream.of(moved).filterKeys(from -> !ccs.containsKey(from)).toMap();
        for (var profile : ds.getProfiles()) {
            renumber(profile.getButtonData(), moved);
            renumber(profile.getDblButtonData(), moved);
            renumber(profile.getReleaseButtonData(), moved);
            renumber(profile.getHoldButtonData(), moved);
            renumber(profile.getDialData(), alone);
            renumber(profile.getKnobSettings(), alone);
            renumber(profile.getOscBinding(), alone);
            renumber(profile.getOutputData(), alone);
            renumber(profile.getBanks(), alone);
            profile.setNotifications(renumberControls(profile.getNotifications(), alone));
        }
        ds.setNotifications(renumberControls(ds.getNotifications(), alone));
        ds.setNotificationShow(renumberControls(ds.getNotificationShow(), alone));
        var saved = templates.saveUser(template);
        log.info("MIDI device {} runs template {}, made of the {} controls it learned", name, saved.id(), indices.size());
        store(deviceId, saved, c -> {
            c.keySet().removeIf(k -> LEARNED_ID.matcher(k).matches());
            indices.forEach((id, idx) -> c.put(CFG_TEMPLATE_INDEX + id, String.valueOf(idx)));
        });
        return saved;
    }

    /** A control id a device learned before templates: {@code cc7.ch0}, {@code note36.ch9}. */
    private static final java.util.regex.Pattern LEARNED_ID = java.util.regex.Pattern.compile("(cc|note)(\\d+)\\.ch(\\d+)");

    private static MidiTemplate.InputBinding learnedBinding(String id) {
        var m = LEARNED_ID.matcher(id);
        if (!m.matches()) {
            throw new IllegalArgumentException("Not a learned control: " + id);
        }
        var type = m.group(1).equals("cc") ? MidiTemplate.InputType.cc : MidiTemplate.InputType.note;
        return new MidiTemplate.InputBinding(type, Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), null, null, null);
    }

    /** Moves the entries of {@code map} from each index of {@code moves} to the one it maps to, all at once. */
    private static <V> void renumber(@Nullable Map<Integer, V> map, Map<Integer, Integer> moves) {
        if (map == null || moves.isEmpty()) {
            return;
        }
        var taken = new LinkedHashMap<Integer, V>();
        moves.forEach((from, to) -> {
            var value = map.remove(from);
            if (value != null) {
                taken.put(to, value);
            }
        });
        map.putAll(taken);
    }

    /** {@link #renumber} for what is kept by a control's name ({@code control:<index>}): its conditions and notifications. */
    @Nullable
    private static <V> Map<String, V> renumberControls(@Nullable Map<String, V> map, Map<Integer, Integer> moves) {
        if (map == null || moves.isEmpty()) {
            return map;
        }
        var names = EntryStream.of(moves).mapKeys(i -> AlertService.TEMPLATE_CONTROL + i).mapValues(i -> AlertService.TEMPLATE_CONTROL + i).toMap();
        return EntryStream.of(map).mapKeys(control -> names.getOrDefault(control, control)).toCustomMap(LinkedHashMap::new);
    }

    /**
     * Runs the device from template {@code templateId}: stores the choice in one save and, when the device is open, reopens
     * it so its controls and picture follow. A device that is not open yet (its port in use by another program) keeps the
     * choice for when it opens.
     */
    public synchronized void setTemplate(String deviceId, String templateId) {
        var template = templates.find(templateId).orElseThrow(() -> new IllegalArgumentException("No MIDI template " + templateId));
        store(deviceId, template, cfg -> {
        });
    }

    /**
     * Adds device {@code deviceId}: it runs template {@code templateId}, or a new, empty one named after it when null, and
     * opens. Returns the template's id.
     */
    public synchronized String add(String deviceId, @Nullable String templateId) {
        var template = templateId == null ? null
                : templates.find(templateId).orElseThrow(() -> new IllegalArgumentException("No MIDI template " + templateId));
        if (template == null) {
            var name = nameOf(deviceId).orElseThrow(() -> new IllegalArgumentException("No MIDI device " + deviceId));
            template = templates.saveUser(TemplateLearning.empty(name));
        }
        store(deviceId, template, cfg -> cfg.remove(CFG_DISCONNECTED));
        rescan();
        return template.id();
    }

    /** Gives device {@code deviceId} a new, empty template named after it; returns its id. */
    public synchronized String newTemplate(String deviceId) {
        var cfg = persistedConfigFor(deviceId);
        var name = nameOf(deviceId).orElseGet(() -> cfg == null ? null : cfg.get(CFG_NAME));
        if (name == null) {
            throw new IllegalArgumentException("No MIDI device " + deviceId);
        }
        var template = templates.saveUser(emptyTemplate(deviceId, name));
        store(deviceId, template, c -> {
        });
        return template.id();
    }

    /**
     * Lets go of device {@code deviceId}, so another program can use it, or opens it again. A device let go of stays closed,
     * also after a restart, until it is connected again.
     */
    public synchronized void setConnected(String deviceId, boolean on) {
        if (VirtualDevices.isVirtual(deviceId)) {
            throw new IllegalArgumentException("No MIDI device " + deviceId); // there is no port to let go of
        }
        updateConfig(deviceId, cfg -> setFlag(cfg, CFG_DISCONNECTED, !on));
        if (on) {
            rescan();
            return;
        }
        var device = devices.remove(deviceId);
        if (device != null) {
            device.close();
        }
    }

    /**
     * Closes device {@code deviceId} and opens it again, so it is sent everything it shows anew: for a device that was
     * switched to another mode. Returns whether it is open now.
     */
    public synchronized boolean reconnect(String deviceId) {
        updateConfig(deviceId, cfg -> cfg.remove(CFG_DISCONNECTED));
        var device = devices.remove(deviceId);
        if (device != null) {
            device.close();
        }
        rescan();
        return devices.containsKey(deviceId);
    }

    /** Removes device {@code deviceId} with its actions; it is not opened again until it is added again. Its template stays. */
    public synchronized void remove(String deviceId) {
        var device = devices.remove(deviceId);
        if (device != null) {
            device.close();
        }
        var save = saveService.get();
        if (save != null && save.getDevices().remove(deviceId) != null) {
            VirtualDeviceShortcuts.remove(save, deviceId); // or it would go on taking its keys for nothing
            saveService.save();
        }
    }

    /** The template and whether it was let go of, of every MIDI device that was added, by device id. */
    public Map<String, DeviceStatus> statuses() {
        var save = saveService.get();
        var out = new LinkedHashMap<String, DeviceStatus>();
        if (save == null) {
            return out;
        }
        save.getDevices().forEach((id, ds) -> {
            if (PROVIDER_ID.equals(ds.getProviderId()) || id.startsWith(PROVIDER_ID + ":")) {
                var cfg = ds.getProviderConfig() == null ? Map.<String, String>of() : ds.getProviderConfig();
                out.put(id, new DeviceStatus(cfg.get(CFG_TEMPLATE), "true".equals(cfg.get(CFG_DISCONNECTED)), oneLightMeters(cfg)));
            }
        });
        return out;
    }

    /** The meters of the device's template that light one LED at a time, by control id: whether each shows one light instead of a bar. */
    private Map<String, Boolean> oneLightMeters(Map<String, String> cfg) {
        var out = new LinkedHashMap<String, Boolean>();
        Optional.ofNullable(cfg.get(CFG_TEMPLATE)).flatMap(templates::find).ifPresent(template -> template.controls().stream()
                .filter(MidiTemplateCodec::lightsOneLedAtATime).forEach(c -> out.put(c.id(), "true".equals(cfg.get(CFG_ONE_LIGHT + c.id())))));
        return out;
    }

    /** Has a meter that lights one LED at a time show one steady light, or a bar. */
    public synchronized void setOneLight(String deviceId, String controlId, boolean on) {
        var status = statuses().get(deviceId);
        if (status == null || !status.oneLight().containsKey(controlId)) {
            throw new IllegalArgumentException("No such meter " + controlId);
        }
        updateConfig(deviceId, cfg -> setFlag(cfg, CFG_ONE_LIGHT + controlId, on));
    }

    /**
     * A MIDI device as added: its template (null until a save from before templates is given one), whether it was let go of,
     * and which of its meters that light one LED at a time show one light instead of a bar.
     */
    public record DeviceStatus(@Nullable String templateId, boolean disconnected, Map<String, Boolean> oneLight) {
    }

    /** The names of the devices that run template {@code templateId}. */
    public List<String> devicesUsing(String templateId) {
        var save = saveService.get();
        if (save == null) {
            return List.of();
        }
        return StreamEx.ofValues(save.getDevices())
                       .filter(ds -> ds.getProviderConfig() != null && templateId.equals(ds.getProviderConfig().get(CFG_TEMPLATE)))
                       .map(DeviceSave::getDisplayName).toList();
    }

    /** Gives every device that ran template {@code templateId}, now gone, a new, empty template named after it. */
    public synchronized void templateGone(String templateId) {
        if (templates.find(templateId).isPresent()) {
            return; // a built-in the user's template replaced is back
        }
        var save = saveService.get();
        if (save == null) {
            return;
        }
        for (var entry : List.copyOf(save.getDevices().entrySet())) {
            var cfg = entry.getValue().getProviderConfig();
            if (cfg != null && templateId.equals(cfg.get(CFG_TEMPLATE))) {
                var empty = templates.saveUser(emptyTemplate(entry.getKey(), StringUtils.defaultIfBlank(cfg.get(CFG_NAME), entry.getValue().getDisplayName())));
                store(entry.getKey(), empty, c -> {
                });
            }
        }
    }

    private static void setFlag(Map<String, String> cfg, String key, boolean on) {
        if (on) {
            cfg.put(key, "true");
        } else {
            cfg.remove(key);
        }
    }

    /** Changes device {@code deviceId}'s stored config in one save; nothing for a device that was not added. */
    private void updateConfig(String deviceId, Consumer<Map<String, String>> change) {
        var save = saveService.get();
        var ds = save == null ? null : save.getDeviceSave(deviceId);
        if (ds == null) {
            throw new IllegalArgumentException("No MIDI device " + deviceId);
        }
        var cfg = ds.getProviderConfig() == null ? new LinkedHashMap<String, String>() : new LinkedHashMap<>(ds.getProviderConfig());
        change.accept(cfg);
        if (!cfg.equals(ds.getProviderConfig())) {
            ds.setProviderConfig(cfg);
            saveService.save();
        }
    }

    /** Stores that device {@code deviceId} runs {@code template}, with {@code change} to its config, in one save. */
    private void store(String deviceId, MidiTemplate template, Consumer<Map<String, String>> change) {
        store(deviceId, template, change, null);
    }

    /** As {@link #store(String, MidiTemplate, Consumer)}; a device that is new is named {@code newName}, else after its port. */
    private void store(String deviceId, MidiTemplate template, Consumer<Map<String, String>> change, @Nullable String newName) {
        var templateId = template.id();
        var save = saveService.get();
        if (save == null) {
            throw new IllegalStateException("No save loaded");
        }
        var ds = save.getDeviceSave(deviceId);
        var cfg = new LinkedHashMap<String, String>();
        if (ds == null) {
            var name = Optional.ofNullable(newName).or(() -> nameOf(deviceId)).orElseThrow(() -> new IllegalArgumentException("No MIDI device " + deviceId));
            ds = newDeviceSave(save, deviceId, name);
            cfg.put(CFG_NAME, name);
        } else if (ds.getProviderConfig() != null) {
            cfg.putAll(ds.getProviderConfig());
        }
        var before = new LinkedHashMap<>(cfg);
        change.accept(cfg);
        if (StringUtils.equals(cfg.get(CFG_TEMPLATE), templateId) && cfg.equals(before) && ds.getProviderConfig() != null) {
            reconcile(deviceId);
            return;
        }
        if (!cfg.containsKey(CFG_NAME)) {
            nameOf(deviceId).ifPresent(name -> cfg.put(CFG_NAME, name)); // a save without config still learns the port's name
        }
        cfg.put(CFG_TEMPLATE, templateId);
        var indices = templateIndices(cfg);
        TemplateDescriptorFactory.assignIndices(template, indices, nextFreeIndex(cfg));
        indices.forEach((id, idx) -> cfg.put(CFG_TEMPLATE_INDEX + id, String.valueOf(idx)));
        ds.setProviderId(PROVIDER_ID);
        ds.setDeviceKindId(TemplateDescriptorFactory.KIND_PREFIX + template.id());
        ds.setProviderConfig(cfg);
        saveService.save();
        reconcile(deviceId);
    }

    /** Reopens every device whose template was edited, so it runs the saved version. */
    public void templatesChanged() {
        reconcileRunner.execute(this::reconcileAll);
    }

    /**
     * Carries the controls renamed in template {@code templateId} over to their new ids (old id → new id) on every device
     * running it, so the actions stored under a control's index stay with it. Saves when anything moved.
     */
    public synchronized void renameControls(String templateId, Map<String, String> renames) {
        var save = saveService.get();
        if (save == null || renames.isEmpty()) {
            return;
        }
        var changed = false;
        for (var ds : save.getDevices().values()) {
            var cfg = ds.getProviderConfig();
            if (cfg == null || !PROVIDER_ID.equals(ds.getProviderId()) || !templateId.equals(cfg.get(CFG_TEMPLATE))) {
                continue;
            }
            var next = new LinkedHashMap<>(cfg);
            var moved = new LinkedHashMap<String, String>();
            renames.forEach((from, to) -> {
                var index = next.remove(CFG_TEMPLATE_INDEX + from);
                if (index != null && !from.equals(to)) {
                    moved.put(CFG_TEMPLATE_INDEX + to, index);
                } else if (index != null) {
                    moved.put(CFG_TEMPLATE_INDEX + from, index);
                }
            });
            next.putAll(moved); // after every removal, so a swap of two ids keeps both
            if (!next.equals(cfg)) {
                ds.setProviderConfig(next);
                changed = true;
            }
        }
        if (changed) {
            saveService.save();
        }
    }

    /**
     * Removes, on every device running template {@code templateId}, the actions a control whose kind changed has no slot for
     * any more: the presses of one that is no longer pressed, the turns (and banks) of one that no longer turns. Control ids
     * are as saved ({@code renames}: old id → new id). One save, so an undo brings them back.
     */
    public synchronized void dropActionsWithoutSlot(String templateId, MidiTemplate before, MidiTemplate after, Map<String, String> renames) {
        var save = saveService.get();
        if (save == null) {
            return;
        }
        var oldIds = EntryStream.of(renames).invert().toMap((a, b) -> a);
        var lost = new LinkedHashMap<String, boolean[]>(); // control id → {presses lost, turns lost}
        for (var control : after.controls()) {
            var old = StreamEx.of(before.controls()).findFirst(c -> c.id().equals(oldIds.getOrDefault(control.id(), control.id()))).orElse(null);
            if (old == null || old.kind() == control.kind()) {
                continue;
            }
            var presses = presses(old) && !presses(control);
            var turns = turns(old) && !turns(control);
            if (presses || turns) {
                lost.put(control.id(), new boolean[] { presses, turns });
            }
        }
        var changed = false;
        for (var ds : save.getDevices().values()) {
            var cfg = ds.getProviderConfig();
            if (lost.isEmpty() || cfg == null || !PROVIDER_ID.equals(ds.getProviderId()) || !templateId.equals(cfg.get(CFG_TEMPLATE))) {
                continue;
            }
            var indices = templateIndices(cfg);
            for (var entry : lost.entrySet()) {
                var idx = indices.get(entry.getKey());
                if (idx == null) {
                    continue;
                }
                for (var profile : ds.getProfiles()) {
                    if (entry.getValue()[0]) {
                        changed |= profile.getButtonData().remove(idx) != null;
                        changed |= profile.getDblButtonData().remove(idx) != null;
                        changed |= profile.getReleaseButtonData().remove(idx) != null;
                        changed |= profile.getHoldButtonData().remove(idx) != null;
                        var banks = profile.getBanks().get(idx);
                        if (banks != null && !entry.getValue()[1]) {
                            for (var bank : banks.getBanks()) {
                                changed |= bank.getButtonData() != null || bank.getDblButtonData() != null
                                        || bank.getHoldButtonData() != null || bank.getReleaseButtonData() != null;
                                bank.setButtonData(null);
                                bank.setDblButtonData(null);
                                bank.setHoldButtonData(null);
                                bank.setReleaseButtonData(null);
                            }
                        }
                    }
                    if (entry.getValue()[1]) {
                        changed |= profile.getDialData().remove(idx) != null;
                        changed |= profile.getKnobSettings().remove(idx) != null;
                        var banks = profile.getBanks().get(idx);
                        if (banks != null && !entry.getValue()[0]) { // still a button: its banks keep their presses
                            for (var bank : banks.getBanks()) {
                                changed |= bank.getDialData() != null;
                                bank.setDialData(null);
                            }
                        } else {
                            changed |= profile.getBanks().remove(idx) != null;
                        }
                    }
                }
            }
        }
        if (changed) {
            saveService.save();
        }
    }

    /** Whether {@code control} has press actions: a button, touch or pad, or a knob that is pressed too. */
    private static boolean presses(@Nullable MidiTemplate.TemplateControl control) {
        return control != null && (control.kind().digital() || control.takesPress());
    }

    /** Whether {@code control} has turn actions: a fader, knob, encoder or wheel. */
    private static boolean turns(@Nullable MidiTemplate.TemplateControl control) {
        return control != null && !control.kind().digital() && !control.kind().outputOnly();
    }

    /** Reopens every open device whose stored template differs from the one it runs, and opens and closes virtual devices as the save has them, as after an undo. */
    public void onSave(@Observes SaveService.SaveEvent event) {
        reconcileRunner.execute(this::reconcileAll);
    }

    private synchronized void reconcileAll() {
        List.copyOf(devices.keySet()).forEach(this::reconcile);
        openVirtual();
    }

    private void reconcile(String deviceId) {
        var device = devices.get(deviceId);
        if (device == null) {
            return;
        }
        var save = saveService.get();
        if (device.virtual && save != null && save.getDeviceSave(deviceId) == null) {
            device.close();
            devices.remove(deviceId, device);
            return;
        }
        var stored = templateFor(device.name, persistedConfigFor(deviceId));
        if (Objects.equals(stored, device.source)) { // another template, or the same one edited
            return;
        }
        device.close();
        devices.remove(deviceId, device);
        try {
            connect(device.midiId, device.name);
        } catch (RuntimeException e) {
            openProblems.put(device.midiId, String.valueOf(e.getMessage()));
            log.warn("Could not reopen MIDI device {}: {}", device.name, e.getMessage());
        }
    }

    private Optional<String> nameOf(String deviceId) {
        return StreamEx.of(listInputs()).findFirst(i -> deviceIdFor(i.id()).equals(deviceId)).map(MidiPortInfo::name);
    }

    /** A new device's save, named after its MIDI port (X-Touch One, then X-Touch One 2 for a second one). */
    private static DeviceSave newDeviceSave(com.getpcpanel.profile.Save save, String deviceId, String portName) {
        var ds = new DeviceSave(save, PROVIDER_ID, () -> com.getpcpanel.profile.dto.LightingConfig.createAllColor("#0065FF"));
        ds.setDisplayName(freeDisplayName(save, portName));
        save.getDevices().put(deviceId, ds);
        return ds;
    }

    static String freeDisplayName(com.getpcpanel.profile.Save save, String portName) {
        var base = StringUtils.defaultIfBlank(portName, PROVIDER_ID).trim();
        if (!save.doesDeviceDisplayNameExist(base)) {
            return base;
        }
        for (var i = 2; ; i++) {
            var name = base + " " + i;
            if (!save.doesDeviceDisplayNameExist(name)) {
                return name;
            }
        }
    }

    /** The template indices stored in {@code cfg}, by control id. */
    private static Map<String, Integer> templateIndices(@Nullable Map<String, String> cfg) {
        var out = new LinkedHashMap<String, Integer>();
        if (cfg != null) {
            cfg.forEach((key, value) -> {
                if (key.startsWith(CFG_TEMPLATE_INDEX)) {
                    try {
                        out.put(key.substring(CFG_TEMPLATE_INDEX.length()), Integer.parseInt(value.trim()));
                    } catch (NumberFormatException e) {
                        log.debug("Ignoring a corrupt template index {}={}", key, value);
                    }
                }
            });
        }
        return out;
    }

    /**
     * One past the highest index any control of the device has had, also one it learned before templates, so a new control
     * never takes over the profile slot of another.
     */
    static int nextFreeIndex(@Nullable Map<String, String> cfg) {
        if (cfg == null) {
            return 0;
        }
        return StreamEx.ofKeys(cfg).filter(k -> k.startsWith("cc") || k.startsWith("note") || k.startsWith(CFG_TEMPLATE_INDEX))
                       .map(cfg::get).mapToInt(v -> NumberUtils.toInt(v == null ? "" : v.trim(), -1)).max().orElse(-1) + 1;
    }

    /** Hands every message device {@code deviceId} sends to {@code listener} until the returned handle closes; empty for an unknown device. */
    public Optional<AutoCloseable> learn(String deviceId, Consumer<MidiMessage> listener) {
        if (VirtualDevices.isVirtual(deviceId)) {
            return Optional.empty(); // it sends nothing to learn from
        }
        if (devices.containsKey(deviceId)) {
            learners.put(deviceId, listener); // by device id, so learning goes on when the device reopens
            return Optional.of(() -> learners.remove(deviceId, listener));
        }
        // a device that was not added, or was let go of: opened for as long as learning lasts
        var port = StreamEx.of(listInputs()).findFirst(i -> deviceIdFor(i.id()).equals(deviceId)).orElse(null);
        if (port == null) {
            return Optional.empty();
        }
        try {
            var connection = transport.open(port.id(), new MidiListener() {
                @Override
                public void onShort(MidiMessage message) {
                    listener.accept(message);
                }

                @Override
                public void onError(Throwable t) {
                    log.debug("Learning from {} stopped: {}", port.name(), t.getMessage());
                }
            });
            return Optional.of(connection::close);
        } catch (RuntimeException e) {
            log.warn("Unable to open MIDI device {} to learn from it: {}", port.name(), e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Shows a sample on {@code control}'s outputs of device {@code deviceId}: its level at 25 % then 75 %, its light on then
     * off, its text "PCPanel" then blank. False when the device is unknown or can't receive.
     */
    public boolean testOutput(String deviceId, MidiTemplate.TemplateControl tested) {
        // tried on its own: a meter's control to follow is not part of the sample
        var control = new MidiTemplate.TemplateControl(tested.id(), tested.kind(), tested.label(), tested.input(), tested.outputs(), tested.rect(),
                tested.icon(), tested.push(), tested.hideLabel(), tested.ringLeds(), tested.buttonColor(), tested.lightColor(), tested.segments(), null, null, null, tested.inLight(), tested.pressable());
        var r = control.rect();
        var layout = new MidiTemplate.Layout(Math.max(1, r.x() + r.w()), Math.max(1, r.y() + r.h())); // only the control's outputs are checked
        var sample = new MidiTemplate(MidiTemplate.FORMAT_VERSION, "test", "test", null, null, null, List.of(control), layout, null);
        var problems = MidiTemplateValidator.problems(sample);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", problems));
        }
        var device = devices.get(deviceId);
        if (device == null || device.virtual || !device.canReceive()) {
            return false;
        }
        var codec = new MidiTemplateCodec(sample);
        var id = control.id();
        testRunner.execute(() -> {
            device.startSample(id);
            try {
                if (MidiTemplateCodec.showsLevel(control)) {
                    device.sampleLevel(id, codec.encodeLevel(id, 64));
                    testPause.accept(700);
                    device.sampleLevel(id, codec.encodeLevel(id, 191));
                }
                if (MidiTemplateCodec.showsLight(control)) {
                    device.sampleShown(id, codec.encodeLight(id, MidiTemplateCodec.LightState.on), MidiTemplateCodec.LightState.on);
                    testPause.accept(700);
                    device.sampleShown(id, codec.encodeLight(id, MidiTemplateCodec.LightState.off), MidiTemplateCodec.LightState.off);
                }
                if (MidiTemplateCodec.showsMeter(control)) {
                    for (var step = 1; step <= METER_TEST_STEPS; step++) { // sent again and again: a meter falls by itself
                        device.sendMeter(codec, id, 255 * step / METER_TEST_STEPS);
                        testPause.accept(100);
                    }
                    device.sendMeter(codec, id, 0);
                }
                if (MidiTemplateCodec.showsText(control)) {
                    device.sampleShown(id, codec.encodeText(id, "PCPanel"), "PCPanel");
                    testPause.accept(1500);
                    device.sampleShown(id, codec.encodeText(id, ""), "");
                }
            } catch (RuntimeException e) {
                log.warn("Could not try an output of {}: {}", device.name, e.getMessage());
            } finally {
                device.endSample(id);
                eventBus.fire(new FeedbackRefreshEvent(deviceId));
            }
        });
        return true;
    }

    /** Whether device {@code deviceId} is open. */
    public boolean isOpen(String deviceId) {
        return devices.containsKey(deviceId);
    }

    public Optional<FeedbackOutputs> feedbackOutputs(String deviceId) {
        return Optional.ofNullable(devices.get(deviceId)).filter(MidiDevice::canShow).map(d -> d);
    }

    /** The serials of the open devices that can show something. */
    public List<String> feedbackDevices() {
        return StreamEx.ofValues(devices).filter(MidiDevice::canShow).map(d -> d.deviceId).toList();
    }

    /** The template a device runs from, as stored (it may not be installed). */
    @Nullable
    public String templateIdOf(String deviceId) {
        var cfg = persistedConfigFor(deviceId);
        return cfg == null ? null : cfg.get(CFG_TEMPLATE);
    }

    /**
     * Moves a device saved under the id of the Java Sound MIDI transport older builds used ({@code midi:<name> | <vendor>}) to
     * this port's id, so its learned controls and profiles carry over. Only when nothing is saved under the new id.
     */
    private void adoptLegacySave(String deviceId, String name) {
        var save = saveService.get();
        if (save == null || save.getDeviceSave(deviceId) != null) {
            return;
        }
        var prefix = PROVIDER_ID + ":" + name + " | ";
        StreamEx.ofKeys(save.getDevices()).findFirst(key -> key.startsWith(prefix)).ifPresent(legacy -> {
            save.getDevices().put(deviceId, save.getDevices().remove(legacy));
            log.info("MIDI device {} moved from {} to {}", name, legacy, deviceId);
            saveService.save();
        });
    }

    @Nullable
    private Map<String, String> persistedConfigFor(String deviceId) {
        var save = saveService.get();
        if (save == null) {
            return null;
        }
        var ds = save.getDeviceSave(deviceId);
        return ds == null ? null : ds.getProviderConfig();
    }

    /** One connected MIDI device: owns its connection and the template it runs. */
    final class MidiDevice implements FeedbackOutputs, VirtualControls {
        private final String deviceId;
        private final String midiId;
        private final String name;
        private final boolean virtual;
        /** The template as stored. */
        private final MidiTemplate source;
        /** The template as it runs: for a virtual device by the kinds of its controls. */
        private final MidiTemplate template;
        private final MidiTemplateCodec codec;
        /** Template control id → index; see {@link TemplateDescriptorFactory}. */
        private final Map<String, Integer> templateIndex = new LinkedHashMap<>();
        @Nullable private volatile MidiConnection connection;
        private volatile boolean connectedFired;

        MidiDevice(String deviceId, String midiId, String name, MidiTemplate template) {
            this.deviceId = deviceId;
            this.midiId = midiId;
            this.name = name;
            virtual = VirtualDevices.isVirtual(deviceId);
            source = template;
            this.template = virtual ? VirtualTemplate.of(template) : template;
            codec = new MidiTemplateCodec(this.template);
        }

        // synchronized on the same monitor as decodeTemplateMessage(): transport.open() wires the receiver, after which the
        // transport's input thread can decode at any moment, which reads the template indices loaded here.
        synchronized void open() {
            connection = virtual ? NO_PORT : transport.open(midiId, new MidiListener() {
                @Override
                public void onShort(MidiMessage message) {
                    onMessage(message);
                }

                @Override
                public void onError(Throwable t) {
                    MidiDevice.this.onError(t);
                }
            });
            loadTemplateIndex();
            connectedFired = true;
            eventBus.fire(new DeviceScanner.DeviceConnectedEvent(deviceId, null, descriptor()));
            persist();
        }

        private void loadTemplateIndex() {
            var cfg = persistedConfigFor(deviceId);
            templateIndex.putAll(templateIndices(cfg));
            TemplateDescriptorFactory.assignIndices(template, templateIndex, nextFreeIndex(cfg));
        }

        DeviceDescriptor descriptor() {
            return TemplateDescriptorFactory.build(PROVIDER_ID, name, template, templateIndex);
        }

        /** Handles one inbound MIDI message; one no control of the template sends does nothing. A bad message never kills the receiver. */
        void onMessage(MidiMessage msg) {
            var learning = learners.get(deviceId);
            if (learning != null) { // while a template is built, the device's input only teaches it: no action runs
                try {
                    learning.accept(msg);
                } catch (RuntimeException e) {
                    log.debug("Learning on {} failed: {}", name, e.getMessage());
                }
                if (learners.get(deviceId) == learning) {
                    return;
                } // a session that ended on this message (its builder went away) leaves the message to the device
            }
            // decoded under the device's lock, fired after it: an observer may wait for the feedback thread, which writes to
            // this device
            for (var event : decodeTemplateMessage(msg)) {
                try {
                    eventBus.fire(event);
                } catch (RuntimeException e) {
                    log.error("Error handling MIDI input on {}", name, e); // a failing observer never closes the device
                }
            }
        }

        private synchronized List<Object> decodeTemplateMessage(MidiMessage msg) {
            var out = new ArrayList<Object>();
            try {
                if (stripSelected && MidiTemplateCodec.selectsMackieStrip(msg)) {
                    transmit(MidiTemplateCodec.encodeMackieStrip(template.mackieStrip())); // the device just selected another by itself
                }
                var events = codec.decode(msg);
                if (events.isEmpty()) {
                    log.debug("{}: no control of template {} sends {}", name, template.id(), msg);
                }
                for (var event : events) {
                    var idx = templateIndex.get(event.controlId());
                    if (idx == null) {
                        continue;
                    }
                    switch (event) {
                        case MidiTemplateCodec.Analog a -> {
                            if (!isEcho(a)) {
                                movedTo.put(a.controlId(), msg);
                                out.add(new KnobRotateEvent(deviceId, idx, a.value(), false, a.ticks()));
                            }
                        }
                        case MidiTemplateCodec.Button b -> {
                            onTouch(b);
                            out.add(new ButtonPressEvent(deviceId, idx, b.pressed()));
                        }
                    }
                }
            } catch (Throwable t) {
                log.error("Error handling MIDI message on {}", name, t);
            }
            return out;
        }

        // ── feedback ─────────────────────────────────────────────────────

        /** Level, light state or text last sent, by control id. */
        private final Map<String, Object> shown = new HashMap<>();
        /** Controls under an output test, which feedback leaves alone. */
        private final Set<String> sampling = new HashSet<>();
        /** Controls the music visualizer shows on, which feedback leaves alone. */
        private final Set<String> visual = new HashSet<>();
        private final Map<String, Long> levelSentAt = new HashMap<>();
        /** What each meter shows, by control id. */
        private final Map<String, Integer> meters = new HashMap<>();
        /** What buttons have on them in place of what the template gives them, by control id. */
        private final Map<String, ControlFace> faces = new HashMap<>();
        private final Map<String, SteadyLight> steady = new HashMap<>();
        private final MeterScan meterScan = new MeterScan(this::transmit, meterScanRunner);
        private long meterFiredAt = Long.MIN_VALUE / 2;
        private final Map<String, Long> inputAt = new HashMap<>();
        private final Set<String> touched = new HashSet<>();
        /** Where the hand last put each control, as the device sent it. */
        private final Map<String, MidiMessage> movedTo = new HashMap<>();
        /** Whether the template's Mackie strip was selected since the device last went dark. */
        private boolean stripSelected;
        @Nullable private List<Output> outputs;

        boolean canShow() {
            var c = connection;
            return c != null && c.canSend() && (!virtual || uiOpen || deviceId.equals(onScreen));
        }

        @Override
        public String serial() {
            return deviceId;
        }

        @Override
        @Nullable
        public synchronized Object shown(int index, Kind kind) {
            var control = controlAt(index);
            if (kind == Kind.face) {
                return control == null ? null : faces.get(control.id());
            }
            var value = control == null ? null : (kind == Kind.meter ? meters : shown).get(control.id());
            var right = switch (kind) {
                case level, meter -> value instanceof Integer;
                case light -> value instanceof MidiTemplateCodec.LightState;
                case text -> value instanceof String;
                case face -> false;
            };
            return right ? value : null;
        }

        @Override
        public synchronized List<Output> outputs() {
            if (outputs == null) {
                var list = new ArrayList<Output>();
                for (var control : template.controls()) {
                    var idx = templateIndex.get(control.id());
                    if (idx == null) {
                        continue;
                    }
                    var rect = control.rect();
                    if (MidiTemplateCodec.showsLevel(control) || control.kind().relative()) {
                        list.add(new Output(idx, control.id(), control.kind(), Kind.level, 0, rect, MidiTemplateCodec.showsLevel(control)));
                    }
                    if (MidiTemplateCodec.showsLight(control)) {
                        list.add(new Output(idx, control.id(), control.kind(), Kind.light, 0, rect, true));
                    }
                    if (virtual && (control.kind() == MidiTemplate.ControlKind.button || control.kind() == MidiTemplate.ControlKind.pad)) {
                        list.add(new Output(idx, control.id(), control.kind(), Kind.face, 0, rect, true));
                    }
                    if (MidiTemplateCodec.showsMeter(control)) {
                        list.add(new Output(idx, control.id(), control.kind(), Kind.meter, 0, rect, true));
                    }
                    if (MidiTemplateCodec.showsText(control)) {
                        list.add(new Output(idx, control.id(), control.kind(), Kind.text, MidiTemplateCodec.textWidth(control), rect, true));
                    }
                }
                outputs = List.copyOf(list);
            }
            return outputs;
        }

        @Override
        public synchronized void writeLevel(int index, int value) {
            seedLevel(index, value);
            var control = controlAt(index);
            if (control != null && control.kind().relative() && !virtual && movedRecently(control.id())) {
                return; // being turned: its own position is newer than the level read back
            }
            showLevel(index, value);
        }

        @Override
        public synchronized void seedLevel(int index, int value) {
            var control = controlAt(index);
            if (control != null && control.kind().relative() && !movedRecently(control.id())) {
                codec.seed(control.id(), Math.clamp(value, 0, 255));
            }
            if (virtual && control != null && control.kind() != MidiTemplate.ControlKind.fader) { // a fader stands where it is shown
                standAt(control, index, Math.clamp(value, 0, 255));
            }
        }

        @Override
        public synchronized void showLevel(int index, int value) {
            var control = controlAt(index);
            if (control == null || held(control.id())) {
                return;
            }
            var v = Math.clamp(value, 0, 255);
            if (control.kind() == MidiTemplate.ControlKind.fader && handOn(control.id())) {
                return;
            }
            if (virtual && control.kind() == MidiTemplate.ControlKind.fader) {
                standAt(control, index, v);
            }
            if (Objects.equals(shown.get(control.id()), v)) {
                return;
            }
            send(codec.encodeLevel(control.id(), v));
            shown.put(control.id(), v);
            levelSentAt.put(control.id(), clock.getAsLong());
            fireShown();
        }

        // ── a virtual device, used with the mouse ────────────────────────

        /** Controls the mouse holds, which stay where it has them. */
        private final Set<String> grabbed = new HashSet<>();
        /** Where each turning control stands, by control id. */
        private final Map<String, Integer> standing = new HashMap<>();

        /** Puts a turning control nobody holds at the level of what it controls. */
        private void standAt(MidiTemplate.TemplateControl control, int index, int value) {
            if (!turns(control) || handOn(control.id()) || Objects.equals(standing.put(control.id(), value), value)) {
                return;
            }
            eventBus.fire(new ControlPositionEvent(deviceId, index, value));
        }

        @Override
        public synchronized void grab(int index, boolean on) {
            var id = usable(index, turns(controlAt(index))).id();
            if (on) {
                grabbed.add(id);
            } else {
                grabbed.remove(id);
            }
        }

        @Override
        public void press(int index, boolean pressed) {
            var control = usable(index, presses(controlAt(index)));
            eventBus.fire(new ButtonPressEvent(deviceId, index, pressed));
            log.trace("{}: {} {}", name, control.id(), pressed);
        }

        @Override
        public void move(int index, int value) {
            var v = Math.clamp(value, 0, 255);
            synchronized (this) {
                var control = controlAt(index);
                usable(index, turns(control) && !control.kind().relative());
                inputAt.put(control.id(), clock.getAsLong());
                standing.put(control.id(), v);
                if (control.kind() == MidiTemplate.ControlKind.fader) {
                    shown.put(control.id(), v);
                }
            }
            eventBus.fire(new KnobRotateEvent(deviceId, index, v, false, null)); // outside the lock, as onMessage
        }

        @Override
        public void turn(int index, int ticks) {
            MidiTemplateCodec.Analog turned;
            synchronized (this) {
                var control = controlAt(index);
                usable(index, turns(control) && control.kind().relative());
                inputAt.put(control.id(), clock.getAsLong());
                turned = codec.turn(control, ticks);
                standing.put(control.id(), turned.value());
            }
            eventBus.fire(new KnobRotateEvent(deviceId, index, turned.value(), false, turned.ticks()));
        }

        private MidiTemplate.TemplateControl usable(int index, boolean can) {
            var control = controlAt(index);
            if (control == null || !can) {
                throw new IllegalArgumentException("Control " + index + " is not used that way");
            }
            return control;
        }

        /** Reports what the outputs show. */
        private void fireShown() {
            eventBus.fire(shown());
        }

        /** Which lights were last told to show, by index: on or blink. */
        private Map<Integer, String> shownLights() {
            var lights = new HashMap<Integer, String>();
            for (var control : template.controls()) {
                var idx = templateIndex.get(control.id());
                if (idx != null && shown.get(control.id()) instanceof MidiTemplateCodec.LightState state && state != MidiTemplateCodec.LightState.off) {
                    lights.put(idx, state.name());
                }
            }
            return lights;
        }

        @Override
        @Nullable
        public ShownText asShown(int index, String text) {
            return template.controls().stream().filter(c -> Integer.valueOf(index).equals(templateIndex.get(c.id())) && MidiTemplateCodec.textLines(c) != null).findFirst()
                           .map(c -> codec.shownText(c.id(), text)).orElse(null);
        }

        /** What each display shows, by index. */
        private Map<Integer, ShownText> shownTexts() {
            var texts = new HashMap<Integer, ShownText>();
            for (var control : template.controls()) {
                var idx = templateIndex.get(control.id());
                if (idx != null && shown.get(control.id()) instanceof String text) {
                    texts.put(idx, codec.shownText(control.id(), text));
                }
            }
            return texts;
        }

        /** What each level output was last sent, by index. */
        private Map<Integer, Integer> shownLevels() {
            var levels = new HashMap<Integer, Integer>();
            for (var control : template.controls()) {
                var idx = templateIndex.get(control.id());
                if (idx != null && MidiTemplateCodec.showsLevel(control) && shown.get(control.id()) instanceof Integer level) {
                    levels.put(idx, level);
                }
                if (idx != null && meters.get(control.id()) instanceof Integer level && level > 0) {
                    levels.put(idx, level);
                }
            }
            return levels;
        }

        @Override
        public synchronized void writeLight(int index, MidiTemplateCodec.LightState state) {
            var control = controlAt(index);
            if (control == null || held(control.id()) || Objects.equals(shown.get(control.id()), state)) {
                return;
            }
            send(codec.encodeLight(control.id(), state));
            shown.put(control.id(), state);
            fireShown();
        }

        @Override
        public synchronized void writeText(int index, String text) {
            var control = controlAt(index);
            if (control == null || held(control.id()) || Objects.equals(shown.get(control.id()), text)) {
                return;
            }
            send(codec.encodeText(control.id(), text));
            shown.put(control.id(), text);
            fireShown();
        }

        @Override
        public synchronized void writeFace(int index, @Nullable ControlFace face) {
            var control = controlAt(index);
            if (control == null || Objects.equals(faces.get(control.id()), face)) {
                return;
            }
            if (face == null) {
                faces.remove(control.id());
            } else {
                faces.put(control.id(), face);
            }
            fireShown();
        }

        private Map<Integer, ControlFace> shownFaces() {
            var result = new HashMap<Integer, ControlFace>();
            faces.forEach((id, face) -> {
                var idx = templateIndex.get(id);
                if (idx != null) {
                    result.put(idx, face);
                }
            });
            return result;
        }

        @Override
        public synchronized void blank() {
            letGo(Set.copyOf(visual));
            for (var output : outputs()) {
                switch (output.kind()) {
                    case light -> writeLight(output.index(), MidiTemplateCodec.LightState.off);
                    case text -> writeText(output.index(), "");
                    case meter -> showMeter(output.index(), 0);
                    case level, face -> {
                    }
                }
            }
            if (stripSelected) { // its SELECT light goes off too, until something is shown again
                var select = MidiTemplateCodec.encodeMackieStrip(template.mackieStrip()).getLast();
                transmit(List.of(new byte[] { select[0], select[1], 0 }));
                stripSelected = false;
            }
        }

        @Override
        public synchronized int followedIndex(int index) {
            var control = controlAt(index);
            var followed = control == null || control.follows() == null ? null : templateIndex.get(control.follows());
            return followed == null ? -1 : followed;
        }

        /**
         * Sends a meter its level again and again while it shows sound, as a device lets a meter fall by itself; silence is
         * sent once. The drawing hears of it at most every {@link #METER_UI_NANOS}, and at once when it falls silent.
         */
        @Override
        public synchronized void showMeter(int index, int value) {
            var control = controlAt(index);
            if (control == null || !MidiTemplateCodec.showsMeter(control) || held(control.id())) {
                return;
            }
            var v = Math.clamp(value, 0, 255);
            var before = meters.get(control.id());
            if (v == 0 && (before == null || before == 0)) {
                return;
            }
            sendMeter(codec, control.id(), v);
            meters.put(control.id(), v);
            var now = clock.getAsLong();
            if (v == 0 || now - meterFiredAt >= METER_UI_NANOS) {
                meterFiredAt = now;
                fireShown();
            }
        }

        /** Shows {@code value} on a meter, encoded by {@code by}: this device's own codec, or an output test's. */
        synchronized void sendMeter(MidiTemplateCodec by, String controlId, int value) {
            send(by.encodeMeter(controlId, value));
            var leds = by.encodeMeterLeds(controlId, value);
            if (!leds.isEmpty()) {
                var cfg = persistedConfigFor(deviceId);
                if (cfg != null && "true".equals(cfg.get(CFG_ONE_LIGHT + controlId))) {
                    var all = by.encodeMeterLeds(controlId, 255);
                    var led = steady.computeIfAbsent(controlId, id -> new SteadyLight()).next(value, all.size(), clock.getAsLong());
                    leds = led == 0 ? by.encodeMeterLeds(controlId, 0) : List.of(all.get(led - 1));
                }
                meterScan.show(controlId, leds);
            }
        }

        private boolean held(String controlId) {
            return sampling.contains(controlId) || visual.contains(controlId);
        }

        @Override
        public synchronized void showVisual(Map<Integer, Integer> levels, Map<Integer, MidiTemplateCodec.LightState> lights) {
            var frame = new HashSet<String>();
            var changed = false;
            for (var entry : levels.entrySet()) {
                var control = controlAt(entry.getKey());
                if (control == null || sampling.contains(control.id())) {
                    continue;
                }
                frame.add(control.id());
                var v = Math.clamp(entry.getValue(), 0, 255);
                if (MidiTemplateCodec.showsMeter(control)) {
                    if (v > 0 || !Integer.valueOf(0).equals(meters.getOrDefault(control.id(), 0))) {
                        sendMeter(codec, control.id(), v); // a meter falls by itself, so it is sent while it shows sound
                        changed |= !Integer.valueOf(v).equals(meters.put(control.id(), v));
                    }
                } else if (MidiTemplateCodec.showsLevel(control) && !Objects.equals(shown.get(control.id()), v)) {
                    send(codec.encodeLevel(control.id(), v)); // shown only: not where an encoder turns from
                    shown.put(control.id(), v);
                    changed = true;
                }
            }
            for (var entry : lights.entrySet()) {
                var control = controlAt(entry.getKey());
                if (control == null || sampling.contains(control.id())) {
                    continue;
                }
                frame.add(control.id());
                if (!Objects.equals(shown.get(control.id()), entry.getValue())) {
                    send(codec.encodeLight(control.id(), entry.getValue()));
                    shown.put(control.id(), entry.getValue());
                    changed = true;
                }
            }
            var gone = new HashSet<>(visual);
            gone.removeAll(frame);
            visual.addAll(frame);
            if (!gone.isEmpty()) {
                letGo(gone);
                eventBus.fire(new FeedbackRefreshEvent(deviceId));
            }
            var now = clock.getAsLong();
            if (changed && now - meterFiredAt >= METER_UI_NANOS) {
                meterFiredAt = now;
                fireShown();
            }
        }

        @Override
        public synchronized void releaseVisual() {
            if (visual.isEmpty()) {
                return;
            }
            letGo(Set.copyOf(visual));
            fireShown();
            eventBus.fire(new FeedbackRefreshEvent(deviceId));
        }

        /** Hands controls back from the visualizer, dark: feedback shows on them again from its next refresh. */
        private void letGo(Set<String> controlIds) {
            visual.removeAll(controlIds);
            for (var id : controlIds) {
                var idx = templateIndex.get(id);
                var control = idx == null ? null : controlAt(idx);
                if (control == null) {
                    continue;
                }
                if (MidiTemplateCodec.showsMeter(control)) {
                    showMeter(idx, 0);
                } else if (MidiTemplateCodec.showsLight(control)) {
                    writeLight(idx, MidiTemplateCodec.LightState.off);
                } else if (MidiTemplateCodec.showsLevel(control) && control.kind() != MidiTemplate.ControlKind.fader) {
                    showLevel(idx, 0);
                }
            }
        }

        @Nullable
        @Override
        public MidiTemplate template() {
            return template;
        }

        @Override
        @Nullable
        public Integer indexOf(String controlId) {
            return templateIndex.get(controlId);
        }

        @Override
        public synchronized OutputLevelsChangedEvent shown() {
            return new OutputLevelsChangedEvent(deviceId, shownLevels(), shownLights(), shownTexts(), shownFaces());
        }

        @Override
        @Nullable
        public MidiTemplate.TemplateControl controlAt(int index) {
            return StreamEx.of(template.controls()).findFirst(c -> Integer.valueOf(index).equals(templateIndex.get(c.id()))).orElse(null);
        }

        /**
         * Whether a hand is on the fader: its touch sensor is held, or, without a sensor, it moved within the echo window.
         */
        private boolean handOn(String faderId) {
            if (virtual) {
                return grabbed.contains(faderId) || movedRecently(faderId);
            }
            if (template.controls().stream().anyMatch(c -> c.kind() == MidiTemplate.ControlKind.touch)) {
                return !touched.isEmpty();
            }
            return movedRecently(faderId);
        }

        private boolean movedRecently(String controlId) {
            var at = inputAt.get(controlId);
            return at != null && clock.getAsLong() - at < ECHO_WINDOW_NANOS;
        }

        /** The device moving its fader to what was just sent reports that position back; that is not the user's input. With a hand on the fader every move is the hand's. */
        private boolean isEcho(MidiTemplateCodec.Analog input) {
            var sentAt = levelSentAt.get(input.controlId());
            var now = clock.getAsLong();
            var relative = template.controls().stream().anyMatch(c -> c.id().equals(input.controlId()) && c.kind().relative());
            if (!relative && touched.isEmpty() && sentAt != null && now - sentAt < ECHO_WINDOW_NANOS
                && shown.get(input.controlId()) instanceof Integer sent && Math.abs(sent - input.value()) <= SETTLE_TOLERANCE) {
                return true;
            }
            inputAt.put(input.controlId(), now);
            if (!relative) {
                shown.put(input.controlId(), input.value()); // the fader is where the hand put it
            }
            return false;
        }

        private void onTouch(MidiTemplateCodec.Button button) {
            var control = StreamEx.of(template.controls()).findFirst(c -> c.id().equals(button.controlId())).orElse(null);
            if (control == null || control.kind() != MidiTemplate.ControlKind.touch) {
                return;
            }
            if (button.pressed()) {
                touched.add(control.id());
            } else {
                touched.remove(control.id());
                if (touched.isEmpty()) {
                    keepFaders();
                }
            }
        }

        /** Sends each fader the position the hand left it at: a motor fader let go returns to the last position it was sent. */
        private void keepFaders() {
            for (var control : template.controls()) {
                var at = control.kind() == MidiTemplate.ControlKind.fader ? movedTo.remove(control.id()) : null;
                if (at == null || held(control.id()) || !MidiTemplateCodec.showsLevel(control)) {
                    continue;
                }
                if (control.input().type() == MidiTemplate.InputType.pitchBend) { // its exact position, finer than 0–255
                    send(List.of(new byte[] { (byte) at.status(), (byte) at.data1(), (byte) at.data2() }));
                } else if (shown.get(control.id()) instanceof Integer level) {
                    send(codec.encodeLevel(control.id(), level));
                }
                levelSentAt.put(control.id(), clock.getAsLong());
            }
        }

        boolean canReceive() {
            var c = connection;
            return c != null && c.canSend();
        }

        /**
         * Sends a sample of {@code controlId}'s level, which the fader may echo. What the device shows of it is no longer
         * known, so the next refresh sends its real state again.
         */
        synchronized void sampleLevel(String controlId, List<byte[]> messages) {
            send(messages);
            levelSentAt.put(controlId, clock.getAsLong());
        }

        /** Holds a control for an output test: feedback leaves it alone until {@link #endSample}. */
        synchronized void startSample(String controlId) {
            sampling.add(controlId);
        }

        /** Ends an output test; what the device showed of the control is no longer known, so the next refresh sends it. */
        synchronized void endSample(String controlId) {
            sampling.remove(controlId);
            var tested = shown.remove(controlId);
            if (tested instanceof MidiTemplateCodec.LightState || tested instanceof String) {
                fireShown();
            }
        }

        /** Shows a light's state or a display's text for an output test, in the drawing too. */
        synchronized void sampleShown(String controlId, List<byte[]> messages, Object value) {
            send(messages);
            shown.put(controlId, value);
            fireShown();
        }

        /** Sends what a control shows, on the template's Mackie strip. */
        private void send(List<byte[]> messages) {
            if (template.mackieStrip() != null && !stripSelected && !messages.isEmpty()) {
                stripSelected = true;
                transmit(MidiTemplateCodec.encodeMackieStrip(template.mackieStrip()));
            }
            transmit(messages);
        }

        private void transmit(List<byte[]> messages) {
            var c = connection;
            if (c == null || !c.canSend()) {
                return;
            }
            for (var m : messages) {
                try {
                    if ((m[0] & 0xFF) == 0xF0) {
                        c.sendSysex(m);
                    } else {
                        c.send(new MidiMessage(m[0] & 0xFF, m.length > 1 ? m[1] & 0x7F : 0, m.length > 2 ? m[2] & 0x7F : 0));
                    }
                } catch (RuntimeException e) {
                    log.debug("Could not send to MIDI device {}: {}", name, e.getMessage());
                }
            }
        }

        private void persist() {
            var save = saveService.get();
            if (save == null) {
                return;
            }
            var ds = save.getDeviceSave(deviceId);
            var isNew = ds == null;
            if (ds == null) {
                ds = newDeviceSave(save, deviceId, name);
            }
            // Merged into what is stored, so the indices of another template's controls keep their profile slots.
            var cfg = ds.getProviderConfig() == null ? new LinkedHashMap<String, String>() : new LinkedHashMap<>(ds.getProviderConfig());
            cfg.put(CFG_NAME, name);
            templateIndex.forEach((id, idx) -> cfg.put(CFG_TEMPLATE_INDEX + id, String.valueOf(idx)));
            var kind = TemplateDescriptorFactory.KIND_PREFIX + template.id();
            if (!isNew && cfg.equals(ds.getProviderConfig()) && PROVIDER_ID.equals(ds.getProviderId()) && kind.equals(ds.getDeviceKindId())) {
                return; // nothing to write: no undo step for a device that opens as it was
            }
            ds.setProviderId(PROVIDER_ID);
            ds.setDeviceKindId(kind);
            ds.setProviderConfig(cfg);
            saveService.save();
        }

        private void onError(Throwable t) {
            log.warn("MIDI error on {}: {}", name, t.getMessage());
            close();
            devices.remove(deviceId, this);
        }

        void close() {
            meterScan.stop();
            var c = connection;
            connection = null;
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable t) {
                    log.debug("Error closing MIDI connection {}", name, t);
                }
            }
            if (connectedFired) {
                connectedFired = false;
                eventBus.fire(new DeviceScanner.DeviceDisconnectedEvent(deviceId));
            }
        }
    }

    /** What a virtual device is used through. A control that isn't there, or isn't used that way, is refused. */
    public interface VirtualControls {
        MidiTemplate template();

        @Nullable
        MidiTemplate.TemplateControl controlAt(int index);

        @Nullable
        Integer indexOf(String controlId);

        /** What its rings, meters, lights and displays show. */
        OutputLevelsChangedEvent shown();

        void press(int index, boolean pressed);

        /** Puts a fader or knob at {@code value}, 0–255. */
        void move(int index, int value);

        /** Turns an encoder or wheel, negative downwards. */
        void turn(int index, int ticks);

        /** Holds a control where the mouse has it, or lets go of it. */
        void grab(int index, boolean on);
    }

    /** The port of a virtual device: always open, and what is sent to it goes nowhere. */
    private static final MidiConnection NO_PORT = new MidiConnection() {
        @Override
        public String deviceId() {
            return "";
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public boolean canSend() {
            return true;
        }

        @Override
        public void send(MidiMessage message) {
        }

        @Override
        public void sendSysex(byte[] data) {
        }

        @Override
        public void close() {
        }
    };

    private static String ccLabel(String id) {
        return id.toUpperCase().replace("CC", "CC ").replace(".CH", " ch");
    }

    private static String noteLabel(String id) {
        return id.replace("note", "Note ").replace(".ch", " ch");
    }
}
