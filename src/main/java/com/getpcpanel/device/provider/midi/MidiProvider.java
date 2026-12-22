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

import com.getpcpanel.device.descriptor.AnalogInputSpec;
import com.getpcpanel.device.descriptor.AnalogKind;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.DigitalInputSpec;
import com.getpcpanel.device.descriptor.DiscoveryMode;
import com.getpcpanel.device.feedback.FeedbackOutputs;
import com.getpcpanel.device.feedback.OutputLevelsChangedEvent;
import com.getpcpanel.device.feedback.FeedbackRefreshEvent;
import com.getpcpanel.device.provider.DeviceProvider;
import com.getpcpanel.device.provider.midi.MidiProtocol.MidiEvent;
import com.getpcpanel.device.provider.midi.MidiProtocol.MidiKind;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiConnection;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiListener;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiPortInfo;
import com.getpcpanel.device.provider.midi.template.LearnedSource;
import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;
import com.getpcpanel.device.provider.midi.template.MidiTemplateValidator;
import com.getpcpanel.device.provider.midi.template.TemplateDescriptorFactory;
import com.getpcpanel.device.provider.midi.template.TemplateLearning;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.SaveService;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * The MIDI {@link DeviceProvider}: an auto-discovered controller whose faders/knobs (CONTROL_CHANGE)
 * drive analog actions and whose pads (NOTE_ON/NOTE_OFF) act as buttons, through the existing command
 * layer. A MIDI device is a lightless {@code GenericDevice} (MIDI output is Phase 6).
 *
 * <p>Discovery is {@code AUTO}: {@link #start()} (and {@link #rescan()}) enumerate MIDI input devices
 * via the {@link MidiTransport} and open each one that was added ({@link #add}) and not disconnected by hand, so a device
 * the app was not asked to use stays free for other programs. A new device runs a template ({@link TemplateLearning} makes
 * an empty one), which can grow as it is used ({@link #CFG_LEARN}). A device added before templates existed learns: its
 * {@link DeviceDescriptor} starts
 * empty and <em>grows</em> as controls are first seen (like Deej learns its slider count): a new CC
 * adds an {@code AnalogInputSpec}, a new note adds a {@code DigitalInputSpec}, keyed by a stable index
 * from {@link MidiControlIndex}. CC and NOTE never share an index. Each message normalizes MIDI 0-127
 * to the canonical 0-255 domain and fires the same {@code KnobRotateEvent}/{@code ButtonPressEvent}
 * the {@code InputInterpreter} consumes, so a MIDI control is handled exactly like a PCPanel control.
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
    public static final String DEVICE_KIND_ID = "midi";
    /** providerConfig key holding the MIDI device's display name (the rest are learned id->index). */
    public static final String CFG_NAME = "midi.name";
    /** providerConfig key holding the id of the template the device runs from; absent for a learned device. */
    public static final String CFG_TEMPLATE = "midi.template";
    /** providerConfig key prefix of a template control's index ({@code tpl.<control id>}). */
    public static final String CFG_TEMPLATE_INDEX = "tpl.";
    /** providerConfig key, "true" while a template device learns the controls it has no control for as they are used. */
    public static final String CFG_LEARN = "midi.learn";
    /** providerConfig key, "true" for a device let go of by hand: it stays closed, also after a restart, until connected again. */
    public static final String CFG_DISCONNECTED = "midi.disconnected";

    /** How long after a fader moves, or after its position is sent, a matching report counts as the hand or the echo. */
    static final long ECHO_WINDOW_NANOS = 300_000_000L;
    /** How often the drawing hears of a meter's level. */
    static final long METER_UI_NANOS = 100_000_000L;
    /** The steps an output test fills a meter in, 100 ms apart. */
    private static final int METER_TEST_STEPS = 12;

    @Inject MidiTransport transport;
    /** Monotonic nanoseconds; tests replace it. */
    LongSupplier clock = System::nanoTime;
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
    /** What each source sent while its device learned on use, by {@code <device id>|<source key>}. */
    private final Map<String, LearnedSource> learnedSources = new ConcurrentHashMap<>();
    /** The kind learning gave each control it added, by {@code <device id>|<source key>}: changed again only while nobody changed it. */
    private final Map<String, MidiTemplate.ControlKind> guessed = new ConcurrentHashMap<>();
    /** Sources a control is being added or changed for, so a control turned on is added once. */
    private final Set<String> pendingLearn = ConcurrentHashMap.newKeySet();
    /** Why a present port did not open (another program holds it…), by MIDI id; cleared when it opens. */
    private final Map<String, String> openProblems = new ConcurrentHashMap<>();
    /** Ports whose open failure was logged at WARN; later failures of the same port log at DEBUG. */
    private final Set<String> warnedOpenFailures = ConcurrentHashMap.newKeySet();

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
     * connected (also reconnecting persisted devices so their learned indices + bound profile survive a
     * restart), and disconnects any device that has disappeared (unplugged) so the UI updates and a
     * re-plug reopens it. Idempotent and safe to call periodically.
     */
    public synchronized void rescan() {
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
            if (!present.contains(entry.getValue().midiId)) {
                log.info("MIDI device {} disappeared; disconnecting", entry.getValue().name);
                entry.getValue().close();
                devices.remove(entry.getKey(), entry.getValue());
            }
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
        var persisted = persistedConfigFor(deviceId);
        var index = MidiControlIndex.fromPersisted(stripName(persisted));
        var device = new MidiDevice(deviceId, midiId, name, index, templateFor(name, persisted));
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
            log.warn("MIDI device {} uses template {}, which is not installed; its controls are learned instead", name, templateId);
        }
        return template;
    }

    /**
     * Runs the device from template {@code templateId}, or learns its controls when null: stores the choice in one save
     * and, when the device is open, reopens it so its controls and picture follow. A device that is not open yet (its port
     * in use by another program) keeps the choice for when it opens.
     */
    public synchronized void setTemplate(String deviceId, @Nullable String templateId) {
        var template = templateId == null ? null
                : templates.find(templateId).orElseThrow(() -> new IllegalArgumentException("No MIDI template " + templateId));
        store(deviceId, template, cfg -> {
        });
    }

    /**
     * Adds device {@code deviceId}: it runs template {@code templateId}, or a new, empty one named after it when null, and
     * opens. With {@code learn} it learns the controls the template lacks as they are used. Returns the template's id.
     */
    public synchronized String add(String deviceId, @Nullable String templateId, boolean learn) {
        var template = templateId == null ? null
                : templates.find(templateId).orElseThrow(() -> new IllegalArgumentException("No MIDI template " + templateId));
        if (template == null) {
            var name = nameOf(deviceId).orElseThrow(() -> new IllegalArgumentException("No MIDI device " + deviceId));
            template = templates.saveUser(TemplateLearning.empty(name));
        }
        store(deviceId, template, cfg -> {
            cfg.remove(CFG_DISCONNECTED);
            setFlag(cfg, CFG_LEARN, learn);
        });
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
        var template = templates.saveUser(TemplateLearning.empty(name));
        store(deviceId, template, c -> {
        });
        return template.id();
    }

    /** Switches learning the controls the template lacks, as they are used, on or off for device {@code deviceId}. */
    public synchronized void setLearning(String deviceId, boolean on) {
        updateConfig(deviceId, cfg -> setFlag(cfg, CFG_LEARN, on));
        var device = devices.get(deviceId);
        if (device != null) {
            device.learning = on;
        }
        learnedSources.keySet().removeIf(k -> k.startsWith(deviceId + "|"));
    }

    /**
     * Lets go of device {@code deviceId}, so another program can use it, or opens it again. A device let go of stays closed,
     * also after a restart, until it is connected again.
     */
    public synchronized void setConnected(String deviceId, boolean on) {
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

    /** Removes device {@code deviceId} with its actions; it is not opened again until it is added again. Its template stays. */
    public synchronized void remove(String deviceId) {
        var device = devices.remove(deviceId);
        if (device != null) {
            device.close();
        }
        var save = saveService.get();
        if (save != null && save.getDevices().remove(deviceId) != null) {
            saveService.save();
        }
    }

    /** Learning and disconnected, of every MIDI device that was added, by device id. */
    public Map<String, DeviceStatus> statuses() {
        var save = saveService.get();
        var out = new LinkedHashMap<String, DeviceStatus>();
        if (save == null) {
            return out;
        }
        save.getDevices().forEach((id, ds) -> {
            if (PROVIDER_ID.equals(ds.getProviderId()) || id.startsWith(PROVIDER_ID + ":")) {
                var cfg = ds.getProviderConfig() == null ? Map.<String, String>of() : ds.getProviderConfig();
                var template = cfg.get(CFG_TEMPLATE);
                out.put(id, new DeviceStatus(template, template == null || "true".equals(cfg.get(CFG_LEARN)), "true".equals(cfg.get(CFG_DISCONNECTED))));
            }
        });
        return out;
    }

    /** A MIDI device as added: its template (null for one that learns its controls without one), whether it learns, and whether it was let go of. */
    public record DeviceStatus(@Nullable String templateId, boolean learning, boolean disconnected) {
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
                var empty = templates.saveUser(TemplateLearning.empty(StringUtils.defaultIfBlank(cfg.get(CFG_NAME), entry.getValue().getDisplayName())));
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

    /** Stores that device {@code deviceId} runs {@code template} (learns, when null), with {@code change} to its config, in one save. */
    private void store(String deviceId, @Nullable MidiTemplate template, Consumer<Map<String, String>> change) {
        var templateId = template == null ? null : template.id();
        var save = saveService.get();
        if (save == null) {
            throw new IllegalStateException("No save loaded");
        }
        var ds = save.getDeviceSave(deviceId);
        var cfg = new LinkedHashMap<String, String>();
        if (ds == null) {
            var name = nameOf(deviceId).orElseThrow(() -> new IllegalArgumentException("No MIDI device " + deviceId));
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
        if (template == null) {
            cfg.remove(CFG_TEMPLATE);
        } else {
            cfg.put(CFG_TEMPLATE, templateId);
            var indices = templateIndices(cfg);
            TemplateDescriptorFactory.assignIndices(template, indices, nextFreeIndex(cfg));
            indices.forEach((id, idx) -> cfg.put(CFG_TEMPLATE_INDEX + id, String.valueOf(idx)));
        }
        ds.setProviderId(PROVIDER_ID);
        ds.setDeviceKindId(template == null ? DEVICE_KIND_ID : TemplateDescriptorFactory.KIND_PREFIX + template.id());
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

    /** Reopens every open device whose stored template differs from the one it runs, as after an undo. */
    public void onSave(@Observes SaveService.SaveEvent event) {
        reconcileRunner.execute(this::reconcileAll);
    }

    private synchronized void reconcileAll() {
        List.copyOf(devices.keySet()).forEach(this::reconcile);
    }

    private void reconcile(String deviceId) {
        var device = devices.get(deviceId);
        if (device == null) {
            return;
        }
        var stored = templateFor(device.name, persistedConfigFor(deviceId));
        if (Objects.equals(stored, device.template)) { // another template, or the same one edited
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
     * One past the highest index any control of the device has had, learned or from a template, so a control new to
     * one mode never takes over the profile slot of a control of the other.
     */
    static int nextFreeIndex(@Nullable Map<String, String> cfg) {
        if (cfg == null) {
            return 0;
        }
        return StreamEx.ofKeys(cfg).filter(k -> k.startsWith("cc") || k.startsWith("note") || k.startsWith(CFG_TEMPLATE_INDEX))
                       .map(cfg::get).mapToInt(v -> NumberUtils.toInt(v == null ? "" : v.trim(), -1)).max().orElse(-1) + 1;
    }

    /** What an open template device can show; empty for a learned device or one that cannot be sent to. */
    /** Hands every message device {@code deviceId} sends to {@code listener} until the returned handle closes; empty for an unknown device. */
    public Optional<AutoCloseable> learn(String deviceId, Consumer<MidiMessage> listener) {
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
     * A message of a template device that learns on use: a source without a control gets one at the next free spot, and a
     * control learning added is changed when what its source sends shows it is something else (a CC button that turns out
     * to be a knob), as long as nobody changed it since.
     */
    private void learnOnUse(MidiDevice device, MidiMessage msg) {
        var key = LearnedSource.keyOf(msg).filter(TemplateLearning::learnable).orElse(null);
        if (key == null || device.template == null) {
            return;
        }
        var tracked = device.deviceId + "|" + key;
        var source = learnedSources.computeIfAbsent(tracked, k -> new LearnedSource(key));
        source.add(msg);
        var control = TemplateLearning.controlFor(device.template, key);
        var changed = control != null && control.kind() == guessed.get(tracked)
                      && (control.kind() != source.kind() || !Objects.equals(control.input(), source.binding()));
        if ((control == null || changed) && pendingLearn.add(tracked)) {
            reconcileRunner.execute(() -> {
                try {
                    learnControl(device.deviceId, key);
                } catch (RuntimeException e) {
                    log.warn("Could not learn a control of {}: {}", device.name, e.getMessage());
                } finally {
                    pendingLearn.remove(tracked);
                }
            });
        }
    }

    /** Adds the control for source {@code key} to the template device {@code deviceId} runs, or changes what it is; a built-in template is copied first. */
    private synchronized void learnControl(String deviceId, String key) {
        var device = devices.get(deviceId);
        var tracked = deviceId + "|" + key;
        var source = learnedSources.get(tracked);
        if (device == null || !device.learning || source == null) {
            return;
        }
        var template = templateFor(device.name, persistedConfigFor(deviceId));
        if (template == null) {
            return;
        }
        var control = TemplateLearning.controlFor(template, key);
        MidiTemplate next;
        if (control == null) {
            next = TemplateLearning.add(template, source);
        } else if (control.kind() == guessed.get(tracked) && (control.kind() != source.kind() || !Objects.equals(control.input(), source.binding()))) {
            next = TemplateLearning.relearn(template, control.id(), source.kind(), source.binding());
        } else {
            return;
        }
        var builtIn = templates.info(template.id()).map(MidiTemplateRegistry.TemplateInfo::builtIn).orElse(false);
        if (builtIn) { // a template that comes with the app stays as it is: the device moves to a copy
            next = TemplateLearning.copy(next);
        }
        templates.saveUser(next);
        guessed.put(tracked, source.kind());
        if (builtIn) {
            store(deviceId, next, cfg -> {
            });
        }
        reconcileAll();
    }

    /**
     * Shows a sample on {@code control}'s outputs of device {@code deviceId}: its level at 25 % then 75 %, its light on then
     * off, its text "PCPanel" then blank. False when the device is unknown or can't receive.
     */
    public boolean testOutput(String deviceId, MidiTemplate.TemplateControl tested) {
        // tried on its own: a meter's control to follow is not part of the sample
        var control = new MidiTemplate.TemplateControl(tested.id(), tested.kind(), tested.label(), tested.input(), tested.outputs(), tested.rect(),
                tested.icon(), tested.push(), tested.hideLabel(), tested.ringLeds(), tested.buttonColor(), tested.lightColor(), tested.segments(), null, null, null);
        var r = control.rect();
        var layout = new MidiTemplate.Layout(Math.max(1, r.x() + r.w()), Math.max(1, r.y() + r.h())); // only the control's outputs are checked
        var sample = new MidiTemplate(MidiTemplate.FORMAT_VERSION, "test", "test", null, null, null, List.of(control), layout, null);
        var problems = MidiTemplateValidator.problems(sample);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", problems));
        }
        var device = devices.get(deviceId);
        if (device == null || !device.canReceive()) {
            return false;
        }
        var codec = new MidiTemplateCodec(sample);
        var id = control.id();
        testRunner.execute(() -> {
            device.startSample(id);
            try {
                if (MidiTemplateCodec.showsLevel(control)) {
                    device.sample(id, codec.encodeLevel(id, 64), true);
                    testPause.accept(700);
                    device.sample(id, codec.encodeLevel(id, 191), true);
                }
                if (MidiTemplateCodec.showsLight(control)) {
                    device.sampleLight(id, codec.encodeLight(id, MidiTemplateCodec.LightState.on), MidiTemplateCodec.LightState.on);
                    testPause.accept(700);
                    device.sampleLight(id, codec.encodeLight(id, MidiTemplateCodec.LightState.off), MidiTemplateCodec.LightState.off);
                }
                if (MidiTemplateCodec.showsMeter(control)) {
                    for (var step = 1; step <= METER_TEST_STEPS; step++) { // sent again and again: a meter falls by itself
                        device.sample(id, codec.encodeMeter(id, 255 * step / METER_TEST_STEPS), false);
                        testPause.accept(100);
                    }
                    device.sample(id, codec.encodeMeter(id, 0), false);
                }
                if (MidiTemplateCodec.showsText(control)) {
                    device.sample(id, codec.encodeText(id, "PCPanel"), false);
                    testPause.accept(1500);
                    device.sample(id, codec.encodeText(id, ""), false);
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

    /** Strips the reserved name key, leaving only the learned id->index entries for rehydration. */
    @Nullable
    private static Map<String, String> stripName(@Nullable Map<String, String> cfg) {
        if (cfg == null) {
            return null;
        }
        var out = new LinkedHashMap<>(cfg);
        out.remove(CFG_NAME);
        return out;
    }

    /** Builds the descriptor for the controls learned so far on this device. */
    static DeviceDescriptor buildDescriptor(String deviceId, String name, List<AnalogInputSpec> analog, List<DigitalInputSpec> digital) {
        return new DeviceDescriptor(PROVIDER_ID, DEVICE_KIND_ID, name, analog, digital, List.of(), List.of(), null, null);
    }

    /** One connected MIDI device: owns its connection, its index assigner and the learned controls. */
    final class MidiDevice implements FeedbackOutputs {
        private final String deviceId;
        private final String midiId;
        private final String name;
        private final MidiControlIndex index;
        // Insertion order = first-seen order; the descriptor is rebuilt from these on every change.
        private final Map<String, AnalogInputSpec> analog = new LinkedHashMap<>();
        private final Map<String, DigitalInputSpec> digital = new LinkedHashMap<>();
        private final Set<String> known = new HashSet<>();
        @Nullable private final MidiTemplate template;
        @Nullable private final MidiTemplateCodec codec;
        /** Template control id → index; see {@link TemplateDescriptorFactory}. */
        private final Map<String, Integer> templateIndex = new LinkedHashMap<>();
        @Nullable private volatile MidiConnection connection;
        private volatile boolean connectedFired;
        /** Whether controls the template lacks are added to it as they are used. */
        volatile boolean learning;

        MidiDevice(String deviceId, String midiId, String name, MidiControlIndex index, @Nullable MidiTemplate template) {
            this.deviceId = deviceId;
            this.midiId = midiId;
            this.name = name;
            this.index = index;
            this.template = template;
            codec = template == null ? null : new MidiTemplateCodec(template);
            var cfg = persistedConfigFor(deviceId);
            learning = template != null && cfg != null && "true".equals(cfg.get(CFG_LEARN));
        }

        // synchronized on the same monitor as handle(): transport.open() wires the receiver, after which
        // the transport's input thread can call handle() (which mutates analog/digital/known) at
        // any moment. Without this lock, rehydrateFromPersisted() + the initial descriptor()/fire would
        // race a concurrent handle() on those non-thread-safe collections.
        synchronized void open() {
            connection = transport.open(midiId, new MidiListener() {
                @Override
                public void onShort(MidiMessage message) {
                    onMessage(message);
                }

                @Override
                public void onError(Throwable t) {
                    MidiDevice.this.onError(t);
                }
            });
            // Fire connect immediately with an (initially empty, possibly rehydrated) descriptor so
            // DeviceHolder builds the device; a learned device's descriptor then grows as controls arrive.
            if (template == null) {
                rehydrateFromPersisted();
            } else {
                loadTemplateIndex();
            }
            connectedFired = true;
            eventBus.fire(new DeviceScanner.DeviceConnectedEvent(deviceId, null, descriptor()));
            persist();
        }

        private void loadTemplateIndex() {
            var cfg = persistedConfigFor(deviceId);
            templateIndex.putAll(templateIndices(cfg));
            TemplateDescriptorFactory.assignIndices(template, templateIndex, nextFreeIndex(cfg));
        }

        /** Pre-populates specs for any persisted control indices so they render before being touched. */
        private void rehydrateFromPersisted() {
            var cfg = stripName(persistedConfigFor(deviceId));
            if (cfg == null) {
                return;
            }
            for (var id : cfg.keySet()) {
                var idx = index.indexOfId(id);
                if (idx == null) {
                    continue;
                }
                if (id.startsWith("cc")) {
                    analog.computeIfAbsent(id, k -> new AnalogInputSpec(idx, id, ccLabel(id), AnalogKind.KNOB, 0, MidiProtocol.RAW_MAX, false, null));
                } else if (id.startsWith("note")) {
                    digital.computeIfAbsent(id, k -> new DigitalInputSpec(idx, id, noteLabel(id), true));
                }
                known.add(id);
            }
        }

        DeviceDescriptor descriptor() {
            if (template != null) {
                return TemplateDescriptorFactory.build(PROVIDER_ID, name, template, templateIndex);
            }
            return buildDescriptor(deviceId, name, new ArrayList<>(analog.values()), new ArrayList<>(digital.values()));
        }

        /** Handles one inbound MIDI message. A bad/unknown message never kills the receiver. */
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
            if (this.learning) {
                learnOnUse(this, msg);
            }
            if (codec != null) {
                // decoded under the device's lock, fired after it: an observer may wait for the feedback thread,
                // which writes to this device
                for (var event : decodeTemplateMessage(msg)) {
                    try {
                        eventBus.fire(event);
                    } catch (RuntimeException e) {
                        log.error("Error handling MIDI input on {}", name, e); // a failing observer never closes the device
                    }
                }
                return;
            }
            try {
                var decoded = MidiProtocol.decode(msg.status(), msg.data1(), msg.data2());
                if (decoded == null) {
                    return; // pitch-bend / program-change / system message — ignore cleanly
                }
                handle(decoded);
            } catch (Throwable t) {
                log.error("Error handling MIDI message on {}", name, t);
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
            return template != null && c != null && c.canSend();
        }

        @Override
        public String serial() {
            return deviceId;
        }

        @Override
        public synchronized List<Output> outputs() {
            if (outputs == null) {
                var list = new ArrayList<Output>();
                if (template != null) {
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
                        if (MidiTemplateCodec.showsMeter(control)) {
                            list.add(new Output(idx, control.id(), control.kind(), Kind.meter, 0, rect, true));
                        }
                        if (MidiTemplateCodec.showsText(control)) {
                            list.add(new Output(idx, control.id(), control.kind(), Kind.text, MidiTemplateCodec.textWidth(control), rect, true));
                        }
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
            if (control != null && control.kind().relative() && movedRecently(control.id())) {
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
            if (Objects.equals(shown.get(control.id()), v)) {
                return;
            }
            send(codec.encodeLevel(control.id(), v));
            shown.put(control.id(), v);
            levelSentAt.put(control.id(), clock.getAsLong());
            fireShown();
        }

        /** Reports what the outputs show; a device without a template (one being learned) has no outputs to report. */
        private void fireShown() {
            if (template == null) {
                return;
            }
            eventBus.fire(new OutputLevelsChangedEvent(deviceId, shownLevels(), shownLights()));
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
        }

        @Override
        public synchronized void blank() {
            letGo(Set.copyOf(visual));
            for (var output : outputs()) {
                switch (output.kind()) {
                    case light -> writeLight(output.index(), MidiTemplateCodec.LightState.off);
                    case text -> writeText(output.index(), "");
                    case meter -> showMeter(output.index(), 0);
                    case level -> {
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
            send(codec.encodeMeter(control.id(), v));
            meters.put(control.id(), v);
            var now = clock.getAsLong();
            if (v == 0 || now - meterFiredAt >= METER_UI_NANOS) {
                meterFiredAt = now;
                fireShown();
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
                        send(codec.encodeMeter(control.id(), v)); // a meter falls by itself, so it is sent while it shows sound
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
        private MidiTemplate.TemplateControl controlAt(int index) {
            if (template == null) {
                return null;
            }
            return StreamEx.of(template.controls()).findFirst(c -> Integer.valueOf(index).equals(templateIndex.get(c.id()))).orElse(null);
        }

        /**
         * Whether a hand is on the fader: its touch sensor is held, or, without a sensor, it moved within the echo window.
         */
        private boolean handOn(String faderId) {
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
         * Sends a sample of {@code controlId}'s output. What the device shows of it is no longer known, so the next refresh
         * sends its real state again; a level sample counts as one the fader may echo.
         */
        synchronized void sample(String controlId, List<byte[]> messages, boolean level) {
            send(messages);
            if (level) {
                levelSentAt.put(controlId, clock.getAsLong());
            }
        }

        /** Holds a control for an output test: feedback leaves it alone until {@link #endSample}. */
        synchronized void startSample(String controlId) {
            sampling.add(controlId);
        }

        /** Ends an output test; what the device showed of the control is no longer known, so the next refresh sends it. */
        synchronized void endSample(String controlId) {
            sampling.remove(controlId);
            if (shown.remove(controlId) instanceof MidiTemplateCodec.LightState) {
                fireShown();
            }
        }

        /** Lights a control's light for an output test, shown in the drawing as it is on the device. */
        synchronized void sampleLight(String controlId, List<byte[]> messages, MidiTemplateCodec.LightState state) {
            send(messages);
            shown.put(controlId, state);
            fireShown();
        }

        /** Sends what a control shows, on the template's Mackie strip. */
        private void send(List<byte[]> messages) {
            if (template != null && template.mackieStrip() != null && !stripSelected && !messages.isEmpty()) {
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

        private synchronized void handle(MidiEvent e) {
            var idx = index.assign(e.kind(), e.channel(), e.number());
            var id = MidiControlIndex.idFor(e.kind(), e.channel(), e.number());
            var grew = ensureControl(e.kind(), id, idx);
            if (grew) {
                // The descriptor changed: re-notify so the UI re-renders and persist the new mapping.
                // DeviceHolder rebuilds the GenericDevice on this event but now carries prior knob
                // rotations forward, so previously-learned controls keep their cached position.
                eventBus.fire(new DeviceScanner.DeviceConnectedEvent(deviceId, null, descriptor()));
                persist();
            }
            if (e.kind() == MidiKind.ANALOG) {
                eventBus.fire(new KnobRotateEvent(deviceId, idx, MidiProtocol.normalize7bit(e.value()), false));
            } else {
                eventBus.fire(new ButtonPressEvent(deviceId, idx, e.pressed()));
            }
        }

        /** Adds a spec for a newly-seen control; returns true if the descriptor grew. */
        private boolean ensureControl(MidiKind kind, String id, int idx) {
            if (!known.add(id)) {
                return false;
            }
            if (kind == MidiKind.ANALOG) {
                analog.put(id, new AnalogInputSpec(idx, id, ccLabel(id), AnalogKind.KNOB, 0, MidiProtocol.RAW_MAX, false, null));
            } else {
                digital.put(id, new DigitalInputSpec(idx, id, noteLabel(id), true));
            }
            return true;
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
            // Merged into what is stored, so a learned device's map and a template's indices survive switching between them.
            var cfg = ds.getProviderConfig() == null ? new LinkedHashMap<String, String>() : new LinkedHashMap<>(ds.getProviderConfig());
            cfg.put(CFG_NAME, name);
            cfg.putAll(index.toPersisted());
            templateIndex.forEach((id, idx) -> cfg.put(CFG_TEMPLATE_INDEX + id, String.valueOf(idx)));
            var kind = template == null ? DEVICE_KIND_ID : TemplateDescriptorFactory.KIND_PREFIX + template.id();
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

    private static String ccLabel(String id) {
        return id.toUpperCase().replace("CC", "CC ").replace(".CH", " ch");
    }

    private static String noteLabel(String id) {
        return id.replace("note", "Note ").replace(".ch", " ch");
    }
}
