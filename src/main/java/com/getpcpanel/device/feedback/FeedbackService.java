package com.getpcpanel.device.feedback;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.alerts.AlertService;
import com.getpcpanel.alerts.ConditionText;
import com.getpcpanel.alerts.ControlConditions;
import com.getpcpanel.alerts.NotificationTemplateNamespace;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.DialValue;
import com.getpcpanel.commands.SoftTakeover;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.DisplayText;
import com.getpcpanel.commands.command.FocusDependent;
import com.getpcpanel.commands.command.LevelReadable;
import com.getpcpanel.commands.command.StateReadable;
import com.getpcpanel.commands.curve.CurveService;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.feedback.FeedbackOutputs.Output;
import com.getpcpanel.device.provider.midi.MidiProvider;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplateCodec.LightState;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.integration.IntegrationStateChanged;
import com.getpcpanel.integration.discord.DiscordSelectionChangedEvent;
import com.getpcpanel.integration.volume.command.CommandVolumeFocusMute;
import com.getpcpanel.integration.volume.command.CommandVolumeProcessMute;
import com.getpcpanel.integration.volume.mutecolor.MuteStateResolver;
import com.getpcpanel.profile.BankChangedEvent;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileSwitchedEvent;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.WindowFocusChangedEvent;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.profile.dto.VisualizerConfig.LightsMode;
import com.getpcpanel.rest.model.dto.OutputDefaultDto;
import com.getpcpanel.rest.model.dto.OutputDefaultDto.By;
import com.getpcpanel.sleepdetection.PanelsDarkEvent;
import com.getpcpanel.template.TemplateResult;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.template.TimeTemplateNamespace;
import com.getpcpanel.template.TemplateService;
import com.getpcpanel.util.concurrent.AppThreads;

import io.quarkus.arc.All;
import io.quarkus.runtime.ShutdownEvent;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;
import lombok.extern.log4j.Log4j2;

/**
 * Shows each control's state on devices that can: a motor fader follows the level of its dial actions, a button's light
 * its action's state, a display a text template. While a line of the control's list counts ({@link AlertService#showingOn}),
 * its light, display, ring or meter shows what that line says instead. Every device is refreshed on
 * the events that change what it shows, first of all {@link IntegrationStateChanged}, and once a second, right after the
 * second changes: for the clock, and to catch anything no event told. Each device sends only what changed. Reads only
 * what the integrations already hold, so a refresh costs little. While the panels are dark the devices show nothing.
 */
@Log4j2
@ApplicationScoped
public class FeedbackService {
    static final long TICK_MILLIS = 1_000;
    /** How long after the second changes the tick comes, so a timer that is slightly early still finds the new second. */
    static final long TICK_MARGIN_MILLIS = 5;
    /** The least time between two refreshes that changes ask for. */
    static final long THROTTLE_MILLIS = 50;
    /** Longer than a device leaves a control alone after it moved (300 ms). */
    static final long SETTLE_MILLIS = 350;
    /** How often a meter is told its level again. */
    static final long METER_MILLIS = 100;
    /** A segment display this short is blank by default, a longer one shows the time. */
    static final int SHORT_SEGMENTS = 3;
    static final String DEFAULT_DISPLAY = "{{ name }}";
    /** What a display shows for a notification that has no text of its own. */
    static final String DEFAULT_NOTIFICATION_TEXT = "{{ notification.app }}";

    @Inject Instance<MidiProvider> midi;
    @Inject DeviceHolder devices;
    @Inject BaseLayerService baseLayer;
    @Inject CurveService curves;
    @Inject TemplateService templates;
    @Inject @All List<MuteStateResolver> muteResolvers;
    @Inject Event<FollowingOutputsChangedEvent> followingEvent;
    @Inject Instance<AlertService> alerts;
    @Inject SoftTakeover takeover;

    /** Where feedback work runs: the feedback thread, so no event thread ever waits on a device. */
    Executor runner = this::onFeedbackThread;
    Consumer<FollowingOutputsChangedEvent> followingChanged = e -> followingEvent.fire(e);
    /** Per device, the outputs last reported to follow something. */
    private final Map<String, Set<Integer>> following = new ConcurrentHashMap<>();
    LongSupplier nanoTime = System::nanoTime;
    /** The time of day, in milliseconds since the epoch. */
    LongSupplier wallClock = System::currentTimeMillis;
    private final AtomicBoolean refreshPending = new AtomicBoolean();
    private volatile long lastRefreshNanos;
    private volatile boolean refreshed;
    private final AtomicBoolean settlePending = new AtomicBoolean();
    private volatile long settledAtNanos;
    /** The levels above 0 of the meters that show a value; only the feedback thread touches these two. */
    private final Map<MeterKey, Integer> meters = new HashMap<>();
    private boolean metersPending;
    /** Held buttons, as {@code serial:index}. */
    private final Set<String> pressed = ConcurrentHashMap.newKeySet();
    /** Motor faders to stand at 0 as what they control is muted, as {@code serial:index}. */
    private final Set<String> mutedFaders = ConcurrentHashMap.newKeySet();
    private volatile boolean dark;
    private volatile boolean stopped;
    private final Object tickerLock = new Object();
    @Nullable private ScheduledExecutorService ticker;
    /** Ticks without a device that shows anything; the ticker stops after {@link #IDLE_TICKS}. */
    private int idleTicks;
    static final int IDLE_TICKS = 5;

    void onConnected(@Observes DeviceHolder.DeviceFullyConnectedEvent event) {
        if (!outputDevices().isEmpty()) {
            startTicking(); // only once a device can show something: a PCPanel alone runs no tick
        }
        var serial = event.device().getSerialNumber();
        runner.execute(() -> {
            if (dark || stopped) {
                outputDevices().stream().filter(o -> o.serial().equals(serial)).forEach(FeedbackOutputs::blank);
            } else {
                refresh(serial, false);
            }
        });
    }

    void onButton(@Observes ButtonPressEvent event) {
        var key = event.serialNum() + ":" + event.button();
        if (event.pressed()) {
            pressed.add(key);
        } else {
            pressed.remove(key);
        }
        runner.execute(() -> refresh(event.serialNum(), false));
        if (outputDevices().stream().anyMatch(o -> o.serial().equals(event.serialNum()))) {
            refreshOnceSettled(); // a touch sensor let go: the fader follows its level again
        }
    }

    void onProfileSwitched(@Observes ProfileSwitchedEvent event) {
        runner.execute(() -> refresh(event.serial(), false));
    }

    void onSave(@Observes SaveService.SaveEvent event) {
        runner.execute(this::refresh);
    }

    void onBankChanged(@Observes BankChangedEvent event) {
        runner.execute(() -> refresh(event.serial(), false));
    }

    void onDiscordSelection(@Observes DiscordSelectionChangedEvent event) {
        runner.execute(() -> refresh(event.serial(), false));
    }

    /** Something an integration knows changed; which outputs read it is not known, so all of them are looked at again. */
    void onStateChanged(@Observes IntegrationStateChanged event) {
        requestRefresh();
    }

    /** What reads the control's position follows it. After {@code InputInterpreter}, which stores that position. */
    void onKnobRotate(@Observes @Priority(Interceptor.Priority.APPLICATION + 600) KnobRotateEvent event) {
        if (outputDevices().stream().anyMatch(o -> o.serial().equals(event.serialNum()))) {
            requestRefresh();
            refreshOnceSettled();
        }
    }

    void onRefreshAsked(@Observes FeedbackRefreshEvent event) {
        if (!outputDevices().isEmpty()) {
            startTicking(); // a virtual device that came into view may be the first to show something
        }
        runner.execute(() -> refresh(event.serial(), false));
    }

    void onFocusChanged(@Observes WindowFocusChangedEvent event) {
        runner.execute(this::refresh);
    }

    void onPanelsDark(@Observes PanelsDarkEvent event) {
        dark = event.dark(); // kept even before a device can show anything, so one that connects while dark stays dark
        runner.execute(() -> {
            if (dark) {
                outputDevices().forEach(FeedbackOutputs::blank);
            } else {
                refresh();
            }
        });
    }

    /** Runs before the providers close their devices, so the devices are left dark. */
    void onShutdown(@Observes @Priority(1) @Nullable ShutdownEvent event) {
        stopped = true;
        runner.execute(() -> outputDevices().forEach(FeedbackOutputs::blank));
        ScheduledExecutorService running;
        synchronized (tickerLock) {
            running = ticker;
        }
        if (running != null) {
            running.shutdown();
            try {
                running.awaitTermination(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void onFeedbackThread(Runnable work) {
        ScheduledExecutorService running;
        synchronized (tickerLock) {
            running = ticker;
        }
        if (running != null && !running.isShutdown()) {
            try {
                running.execute(work);
            } catch (RejectedExecutionException e) {
                // the ticker stopped meanwhile: there is no device to show it
            }
        }
    }

    void startTicking() {
        synchronized (tickerLock) {
            startTickingLocked();
        }
    }

    private void startTickingLocked() {
        if (ticker != null || stopped) {
            return;
        }
        ticker = newTicker();
        idleTicks = 0;
        refreshPending.set(false); // what was queued on a ticker that stopped never ran
        settlePending.set(false);
        ticker.execute(() -> {
            metersPending = false;
            meters.clear();
        });
        scheduleTick(ticker);
    }

    /** The feedback thread. Once shut down it still runs the work that waits, but nothing that was for later. */
    protected ScheduledExecutorService newTicker() {
        var executor = new ScheduledThreadPoolExecutor(1, AppThreads.factory("feedback", true));
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    private void scheduleTick(ScheduledExecutorService on) {
        schedule(on, () -> {
            try {
                tick();
            } finally {
                scheduleTick(on); // refused once it stopped
            }
        }, TICK_MILLIS - Math.floorMod(wallClock.getAsLong(), TICK_MILLIS) + TICK_MARGIN_MILLIS);
    }

    boolean isTicking() {
        synchronized (tickerLock) {
            return ticker != null;
        }
    }

    /** Ends the ticker once no device has shown anything for a while; the next device to connect starts it again. */
    private boolean stopWhenIdle() {
        if (!outputDevices().isEmpty()) {
            idleTicks = 0;
            return false;
        }
        synchronized (tickerLock) {
            if (++idleTicks < IDLE_TICKS || ticker == null || !outputDevices().isEmpty()) { // one may have connected meanwhile
                return false;
            }
            ticker.shutdown();
            ticker = null;
            return true;
        }
    }

    /**
     * Asks for a refresh of what changes on its own. The first request is answered at once, further ones at most every
     * {@link #THROTTLE_MILLIS}, and the last one always is: a stream of changes keeps showing, however long it lasts.
     * Only queues work, so any thread may call it.
     */
    void requestRefresh() {
        if (stopped || outputDevices().isEmpty() || !refreshPending.compareAndSet(false, true)) {
            return;
        }
        var sinceLast = TimeUnit.NANOSECONDS.toMillis(nanoTime.getAsLong() - lastRefreshNanos);
        var delay = refreshed ? Math.clamp(THROTTLE_MILLIS - sinceLast, 0, THROTTLE_MILLIS) : 0;
        if (!later(this::refreshRequested, delay)) {
            refreshPending.set(false); // no ticker yet: the device that starts it is refreshed as it connects
        }
    }

    private void refreshRequested() {
        lastRefreshNanos = nanoTime.getAsLong();
        refreshed = true;
        refreshPending.set(false); // before reading, so a change from here on asks for the next refresh
        refreshAll(true);
    }

    /**
     * A device leaves a control alone while it is moved and just after, so it is brought up to date once it has been left
     * alone for {@link #SETTLE_MILLIS}.
     */
    private void refreshOnceSettled() {
        settledAtNanos = nanoTime.getAsLong() + TimeUnit.MILLISECONDS.toNanos(SETTLE_MILLIS);
        if (settlePending.compareAndSet(false, true) && !later(this::settle, SETTLE_MILLIS)) {
            settlePending.set(false);
        }
    }

    private void settle() {
        settlePending.set(false);
        var left = settledAtNanos - nanoTime.getAsLong();
        if (left <= 0) {
            requestRefresh();
            later(this::requestRefresh, MovedControls.MOVED_MS - SETTLE_MILLIS + 1); // no longer counts as being moved
        } else if (settlePending.compareAndSet(false, true)
                   && !later(this::settle, TimeUnit.NANOSECONDS.toMillis(left) + 1)) { // moved again meanwhile
            settlePending.set(false);
        }
    }

    /** Runs work on the feedback thread after a while; false when there is no such thread, as no device shows anything. */
    private boolean later(Runnable work, long millis) {
        ScheduledExecutorService running;
        synchronized (tickerLock) {
            running = ticker;
        }
        return running != null && schedule(running, work, millis);
    }

    private static boolean schedule(ScheduledExecutorService on, Runnable work, long millis) {
        try {
            on.schedule(work, millis, TimeUnit.MILLISECONDS);
            return true;
        } catch (RejectedExecutionException e) {
            return false; // it stopped meanwhile
        }
    }

    /** Shows a value on a meter, and keeps showing it while it is above 0: a meter may fall by itself. */
    private void showMeter(FeedbackOutputs out, int index, int value) {
        out.showMeter(index, value);
        var key = new MeterKey(out.serial(), index);
        if (value <= 0) {
            meters.remove(key);
            return;
        }
        meters.put(key, value);
        if (!metersPending && later(this::keepMeters, METER_MILLIS)) {
            metersPending = true;
        }
    }

    private void keepMeters() {
        metersPending = false;
        if (dark || stopped) {
            meters.clear();
            return;
        }
        var shown = Map.copyOf(meters);
        meters.clear(); // a device that is gone leaves its meters behind
        for (var out : outputDevices()) {
            shown.forEach((key, value) -> {
                if (key.serial().equals(out.serial())) {
                    try {
                        showMeter(out, key.index(), value);
                    } catch (RuntimeException e) {
                        log.debug("Keeping meter {} of {} up failed", key.index(), key.serial(), e);
                    }
                }
            });
        }
    }

    private record MeterKey(String serial, int index) {
    }

    /** Brings every device up to date. */
    public void refresh() {
        refreshAll(false);
    }

    /** The refresh of every second: leaves what follows the focused application to the focus events. */
    void tick() {
        if (stopWhenIdle()) {
            return;
        }
        refreshAll(true);
    }

    private void refreshAll(boolean tick) {
        try {
            outputDevices().forEach(out -> refresh(out, tick));
        } catch (RuntimeException e) {
            log.debug("Feedback refresh failed", e);
        }
    }

    void refresh(String serial, boolean tick) {
        outputDevices().stream().filter(o -> o.serial().equals(serial)).forEach(out -> refresh(out, tick));
    }

    /** Runs on the feedback thread only, so a device's writes never wait on anything an input thread holds. */
    private void refresh(FeedbackOutputs out, boolean tick) {
        if (dark || stopped) {
            return;
        }
        var serial = out.serial();
        var profile = profileOf(serial).orElse(null);
        if (profile == null) {
            return;
        }
        var follows = new HashSet<Integer>();
        for (var output : out.outputs()) {
            try {
                if (visualizable(output) && follows(serial, profile, output)) {
                    follows.add(output.index());
                }
                switch (output.kind()) {
                    case level -> showLevel(out, serial, profile, output, tick);
                    case light -> {
                        var setting = outputSetting(serial, profile, output.index());
                        var fixed = setting != null && StringUtils.isNotBlank(setting.getCondition());
                        if (!tick || fixed || hasList(serial, output.index()) || !followsFocus(baseLayer.effectiveButton(serial, profile, output.index()))) { // focus events refresh the rest
                            out.writeLight(output.index(), light(serial, profile, output.index()));
                        }
                    }
                    case text -> out.writeText(output.index(), text(out, serial, profile, output));
                    case face -> out.writeFace(output.index(), face(serial, profile, output.index()));
                    case meter -> {
                        var value = meterValue(serial, profile, output.index());
                        if (value.isPresent()) { // the audio-level thread shows the others
                            showMeter(out, output.index(), value.getAsInt());
                        } else {
                            meters.remove(new MeterKey(serial, output.index()));
                        }
                    }
                }
            } catch (RuntimeException e) {
                log.debug("Feedback for {} control {} failed", serial, output.index(), e);
            }
        }
        if (!follows.equals(following.getOrDefault(serial, Set.of()))) {
            following.put(serial, Set.copyOf(follows));
            followingChanged.accept(new FollowingOutputsChangedEvent(serial, follows));
        }
    }

    /** Whether the music visualizer can show on an output: a light, a meter, or an LED ring (never a fader or display). */
    private static boolean visualizable(Output output) {
        return switch (output.kind()) {
            case light, meter -> true;
            case level -> output.shows() && output.controlKind() != ControlKind.fader;
            case text, face -> false;
        };
    }

    /**
     * Whether an output follows something: a light its condition template or (without a fixed condition) its actions'
     * state, a ring its actions' level or a value of its own, and a meter always its source.
     */
    private boolean follows(String serial, Profile profile, Output output) {
        var setting = outputSetting(serial, profile, output.index());
        return switch (output.kind()) {
            case light -> hasConditions(serial, output.index()) || followsAction(serial, profile, output.index())
                    && actionState(serial, output.index(), baseLayer.effectiveButton(serial, profile, output.index())) != null;
            case level -> {
                if (hasConditions(serial, output.index())) {
                    yield true;
                }
                var source = levelSource(setting);
                yield source == OutputSetting.LevelSource.value
                        || source == OutputSetting.LevelSource.actions && position(serial, profile, output.index(), false) != null;
            }
            case meter -> true;
            case text, face -> false;
        };
    }

    /** A fader or ring shows its actions' level, nothing, or a value of its own (the actions' level still seeds an encoder). */
    private void showLevel(FeedbackOutputs out, String serial, Profile profile, Output output, boolean tick) {
        var setting = outputSetting(serial, profile, output.index());
        var source = levelSource(setting);
        var position = position(serial, profile, output.index(), tick);
        var shown = output.controlKind() == ControlKind.fader ? Optional.<String>empty() : notification(serial, output.index()).map(s -> s.alert().level());
        if (shown.isPresent()) {
            if (position != null) {
                out.seedLevel(output.index(), position);
            }
            var value = levelValue(serial, profile, output.index(), shown.get());
            if (value != null) {
                out.showLevel(output.index(), value);
            }
            return;
        }
        if (output.controlKind() == ControlKind.fader && showsMuted(out, serial, profile, output, position, tick)) {
            return;
        }
        switch (source) {
            case actions -> {
                if (position != null) {
                    out.writeLevel(output.index(), position);
                    if (position.equals(out.shown(output.index(), FeedbackOutputs.Kind.level))) { // not while a hand holds it elsewhere
                        takeover.backAtLevel(serial, output.index());
                    }
                }
            }
            case none -> {
                if (output.controlKind() != ControlKind.fader) { // a ring goes dark; a fader stays where it is put
                    out.showLevel(output.index(), 0);
                }
                if (position != null) {
                    out.seedLevel(output.index(), position);
                }
            }
            case value -> {
                if (position != null) {
                    out.seedLevel(output.index(), position);
                }
                var value = levelValue(serial, profile, output.index(), setting.getLevelValue());
                if (value != null) {
                    out.showLevel(output.index(), value);
                }
            }
        }
    }

    /**
     * Has a motor fader at 0 while what it controls is muted ({@link OutputSetting#getZeroWhenMuted}), and tells the pickup so:
     * pushed up from there it does nothing until it passes the level, and let go it returns to 0.
     */
    private boolean showsMuted(FeedbackOutputs out, String serial, Profile profile, Output output, @Nullable Integer position, boolean tick) {
        var index = output.index();
        var key = serial + ":" + index;
        if (!tick || !followsFocus(baseLayer.effectiveDial(serial, profile, index))) { // focus events look at the rest
            if (position != null && atZero(serial, profile, index)) {
                mutedFaders.add(key);
            } else {
                mutedFaders.remove(key);
            }
        }
        if (mutedFaders.contains(key)) {
            out.showLevel(index, 0);
            if (Integer.valueOf(0).equals(out.shown(index, FeedbackOutputs.Kind.level))) { // not while a hand holds it higher
                takeover.putAtZero(serial, index);
            }
            return true;
        }
        return false;
    }

    /** Whether a motor fader is to stand at 0 now, as what its actions control is muted. */
    private boolean atZero(String serial, Profile profile, int index) {
        var setting = outputSetting(serial, profile, index);
        return setting != null && setting.isAtZeroWhenMuted() && levelSource(setting) == OutputSetting.LevelSource.actions
                && Boolean.TRUE.equals(muteState(baseLayer.effectiveDial(serial, profile, index)));
    }

    /** What a meter shows instead of a sound: the level of the line it shows, else its own; empty while it shows a sound. */
    private OptionalInt meterValue(String serial, Profile profile, int index) {
        var showing = notification(serial, index).map(AlertService.Showing::alert).filter(a -> a.level() != null || a.audioSource() != null).orElse(null);
        var setting = outputSetting(serial, profile, index);
        if (showing != null ? showing.level() == null : setting == null || !setting.isMeterValue()) {
            return OptionalInt.empty();
        }
        var value = levelValue(serial, profile, index, showing != null ? showing.level() : setting.getLevelValue());
        return OptionalInt.of(value == null ? 0 : value);
    }

    /** A level's number, 0–100, as 0–255; null when it gives no number. Written as a template or as just its expression. */
    @Nullable
    private Integer levelValue(String serial, Profile profile, int index, @Nullable String template) {
        if (StringUtils.isBlank(template)) {
            return null;
        }
        var rendered = render(levelTemplate(template), new TemplateScope(serial, index, false, baseLayer.effectiveDial(serial, profile, index), null, null, null));
        try {
            var number = Double.parseDouble(StringUtils.trimToEmpty(rendered).replace(',', '.').replace("%", ""));
            return (int) Math.round(Math.clamp(number, 0, 100) * 255 / 100);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** A plain number is itself; anything else without signs is an expression. */
    private static String levelTemplate(String written) {
        return written.strip().matches("[-0-9.,%]+") ? written : ConditionText.template(written);
    }

    /** Where the control stands for the level of its dial actions, or null when none of them knows its level. */
    @Nullable
    private Integer position(String serial, Profile profile, int index, boolean tick) {
        var commands = baseLayer.effectiveDial(serial, profile, index);
        if (commands == null || (tick && followsFocus(commands))) {
            return null;
        }
        for (var command : commands.getCommands()) {
            if (command instanceof DialAction && command instanceof LevelReadable readable) {
                var level = readable.readLevel(serial, index);
                if (level != null) {
                    var settings = baseLayer.effectiveKnobSetting(serial, profile, index);
                    return SoftTakeover.positionFor(new DialValue(curves.calculatorFor(settings), 0), command, level);
                }
            }
        }
        return null;
    }

    /**
     * What the line it shows says ({@link AlertService#showingOn}); without a list the state of its button's action. Else
     * what it is set to otherwise, or lit while held.
     */
    private LightState light(String serial, Profile profile, int index) {
        var showing = notification(serial, index);
        if (showing.isPresent()) {
            return switch (showing.get().effect()) {
                case STEADY -> LightState.on;
                case BLINK, PULSE -> LightState.blink;
                case OFF -> LightState.off;
            };
        }
        if (!hasList(serial, index) && followsAction(serial, profile, index)) {
            var state = actionState(serial, index, baseLayer.effectiveButton(serial, profile, index));
            if (Boolean.TRUE.equals(state)) {
                return LightState.on;
            }
        }
        var setting = outputSetting(serial, profile, index);
        var held = pressed.contains(serial + ":" + index);
        if (setting != null && ConditionText.PRESSED.equals(setting.getCondition())) {
            return held ? LightState.on : LightState.off;
        }
        if (setting != null && StringUtils.isNotBlank(setting.getCondition())) {
            var verdict = ConditionText.verdict(setting.getCondition());
            return verdict == null ? LightState.off : verdict == AlertEffect.BLINK ? LightState.blink : LightState.on;
        }
        var commands = baseLayer.effectiveButton(serial, profile, index);
        return held && actionState(serial, index, commands) == null ? LightState.on : LightState.off;
    }

    /** What a button has on it: what the line it shows gives it, else what it is set to; null for what its template gives it. */
    @Nullable
    private ControlFace face(String serial, Profile profile, int index) {
        var showing = notification(serial, index);
        var line = showing.map(AlertService.Showing::alert).orElse(null);
        if (line != null && StringUtils.isNotBlank(line.icon())) {
            return new ControlFace(line.icon(), null);
        }
        var scope = new TemplateScope(serial, index, true, baseLayer.effectiveButton(serial, profile, index), null, null, null);
        if (line != null && StringUtils.isNotBlank(line.text())) {
            return new ControlFace(null, NotificationTemplateNamespace.with(showing.get().vars(), () -> faceText(line.text(), scope)));
        }
        var setting = outputSetting(serial, profile, index);
        if (setting != null && StringUtils.isNotBlank(setting.getIcon())) {
            return new ControlFace(setting.getIcon(), null);
        }
        return setting == null || StringUtils.isBlank(setting.getText()) ? null : new ControlFace(null, faceText(setting.getText(), scope));
    }

    /** A button has one line. */
    private String faceText(String template, TemplateScope scope) {
        return StringUtils.normalizeSpace(render(template, scope));
    }

    /** Whether a light's list has its own say in when it follows its action. */
    private boolean hasList(String serial, int index) {
        return alerts != null && alerts.isResolvable() && alerts.get().hasList(serial, index);
    }

    private boolean hasConditions(String serial, int index) {
        return alerts != null && alerts.isResolvable() && alerts.get().hasConditions(serial, index);
    }

    private boolean followsAction(String serial, Profile profile, int index) {
        return ControlConditions.followsAction(profile, baseLayer.baseLayer(serial).orElse(null), index);
    }

    /** Whether the button of control {@code index} is held down. */
    public boolean isHeld(String serial, int index) {
        return pressed.contains(serial + ":" + index);
    }

    /** Whether what the press action of control {@code index} controls is on or muted; null when the action has no such state. */
    @Nullable
    public Boolean actionState(String serial, Profile profile, int index) {
        return actionState(serial, index, baseLayer.effectiveButton(serial, profile, index));
    }

    @Nullable
    private Boolean actionState(String serial, int control, @Nullable Commands commands) {
        if (!Commands.hasCommands(commands)) {
            return null;
        }
        for (var command : commands.getCommands()) {
            if (command instanceof StateReadable readable) {
                var state = readable.readState(serial, control);
                if (state != null) {
                    return state;
                }
            }
        }
        return muteState(commands);
    }

    /** Whether what the actions are about is muted; null when they are about nothing that can be. */
    @Nullable
    private Boolean muteState(@Nullable Commands commands) {
        if (!Commands.hasCommands(commands)) {
            return null;
        }
        for (var resolver : muteResolvers) {
            try {
                var muted = resolver.resolve(commands, MuteStateResolver.FOLLOW);
                if (muted.isPresent()) {
                    return muted.get();
                }
            } catch (RuntimeException e) {
                log.debug("Mute resolver {} failed", resolver.getClass().getSimpleName(), e);
            }
        }
        return null;
    }

    /**
     * The display's text template, rendered for the control it belongs with: the device's fader, else its first knob.
     * Without a template a timecode display shows the time, and a display the name of that control's active bank, else
     * what its action names (the selected Discord member), else the action's label.
     */
    private String text(FeedbackOutputs out, String serial, Profile profile, Output output) {
        var notified = notification(serial, output.index()).filter(s -> s.alert().isNotification() || s.alert().text() != null);
        if (notified.isPresent()) {
            var control = attachedControl(out).orElse(output.index());
            var alert = notified.get().alert();
            var template = alert.isNotification() ? StringUtils.defaultIfBlank(alert.text(), DEFAULT_NOTIFICATION_TEXT) : alert.text();
            var scope = new TemplateScope(serial, control, false, baseLayer.effectiveDial(serial, profile, control), null, null, null);
            return NotificationTemplateNamespace.with(notified.get().vars(), () -> render(template, scope));
        }
        var setting = outputSetting(serial, profile, output.index());
        var template = setting == null ? null : setting.getText();
        if (StringUtils.isBlank(template)) {
            if (output.controlKind() == ControlKind.segmentDisplay && output.width() > 0 && output.width() <= SHORT_SEGMENTS) {
                return "";
            }
            if (output.controlKind() == ControlKind.segmentDisplay) {
                // as {{ time.clockWithSeconds }}, which is what the UI goes on from
                return TimeTemplateNamespace.clockWithSeconds(LocalDateTime.ofInstant(Instant.ofEpochMilli(wallClock.getAsLong()), ZoneId.systemDefault()));
            }
        }
        var control = attachedControl(out).orElse(output.index());
        if (StringUtils.isBlank(template)) {
            return defaultText(serial, profile, control, baseLayer.effectiveDial(serial, profile, control));
        }
        var scope = new TemplateScope(serial, control, false, baseLayer.effectiveDial(serial, profile, control), null, null, null);
        return render(template, scope);
    }

    private String defaultText(String serial, Profile profile, int control, @Nullable Commands commands) {
        var bank = baseLayer.activeBankName(serial, profile, control);
        var named = namedText(serial, control, commands);
        if (bank != null || named != null) {
            return bank == null ? named : named == null ? bank : bank + "\n" + named; // a second line goes to the next display line
        }
        return render(DEFAULT_DISPLAY, new TemplateScope(serial, control, false, commands, null, null, null));
    }

    @Nullable
    private static String namedText(String serial, int control, @Nullable Commands commands) {
        if (commands == null) {
            return null;
        }
        for (var command : commands.getCommands()) {
            if (command instanceof DisplayText named) {
                var text = named.displayText(serial, control);
                if (text != null) {
                    return text;
                }
            }
        }
        return null;
    }

    /**
     * What an output shows.
     *
     * @param now   what its settings give now: on, off or blink, a text, or a level in %; null for an audio level, or when
     *              nothing gives a level
     * @param shown what the device was last told to show, in the same form; null when it was told nothing yet
     * @param why   what decides it
     */
    public record Explained(FeedbackOutputs.Kind kind, @Nullable String now, @Nullable String shown, String why) {
    }

    /** Why a motor fader is at 0. */
    public static final String MUTED_TO_ZERO = "what its dial actions control is muted";

    /** What the outputs of a control show with the settings of {@code profile}; empty for a control or device without outputs. */
    public List<Explained> explain(String serial, Profile profile, int index) {
        var out = outputsOf(serial).orElse(null);
        if (out == null) {
            return List.of();
        }
        return out.outputs().stream().filter(o -> o.index() == index && o.shows()).map(output -> {
            var why = why(serial, profile, output); // first, as it waits for what a template asks for the first time
            var shown = out.shown(index, output.kind());
            return new Explained(output.kind(), now(out, serial, profile, output), shown instanceof Integer level ? percent(level) : shown == null ? null : shown.toString(),
                    dark ? "the lights are off, as the PC is locked or asleep" : why);
        }).toList();
    }

    @Nullable
    private String now(FeedbackOutputs out, String serial, Profile profile, Output output) {
        var setting = outputSetting(serial, profile, output.index());
        return switch (output.kind()) {
            case light -> light(serial, profile, output.index()).name();
            case text -> text(out, serial, profile, output);
            case face -> Optional.ofNullable(face(serial, profile, output.index())).map(ControlFace::toString).orElse(null);
            case level -> notification(serial, output.index()).map(s -> s.alert().level()).isPresent()
                    ? percent(levelValue(serial, profile, output.index(), notification(serial, output.index()).get().alert().level())) : switch (levelSource(setting)) {
                case actions -> output.controlKind() == ControlKind.fader && position(serial, profile, output.index(), false) != null && atZero(serial, profile, output.index())
                        ? percent(0) : percent(position(serial, profile, output.index(), false));
                case none -> null;
                case value -> percent(levelValue(serial, profile, output.index(), setting.getLevelValue()));
            };
            case meter -> {
                var value = meterValue(serial, profile, output.index());
                yield value.isPresent() ? percent(value.getAsInt()) : null;
            }
        };
    }

    /**
     * What decides each output of a control while its own field is empty. A display is only told about while the device is
     * connected, as what it shows depends on its other controls.
     */
    public List<OutputDefaultDto> defaults(String serial, Profile profile, int index) {
        var result = new ArrayList<OutputDefaultDto>();
        var base = profile.getOutputData().get(index) == null ? outputSetting(serial, profile, index) : null;
        result.add(base != null && StringUtils.isNotBlank(base.getCondition())
                ? new OutputDefaultDto(OutputDefaultDto.Output.light, By.baseLayer, null, null, null) : lightDefault(serial, profile, index));
        result.add(base != null && base.getLevel() != null
                ? new OutputDefaultDto(OutputDefaultDto.Output.level, By.baseLayer, null, null, null) : levelDefault(serial, profile, index));
        outputsOf(serial).ifPresent(out -> out.outputs().stream().filter(o -> o.index() == index && o.kind() == FeedbackOutputs.Kind.text).findFirst()
                .map(o -> base != null && StringUtils.isNotBlank(base.getText())
                        ? new OutputDefaultDto(OutputDefaultDto.Output.text, By.baseLayer, null, null, null) : textDefault(out, serial, profile, o))
                .ifPresent(result::add));
        return result;
    }

    private OutputDefaultDto lightDefault(String serial, Profile profile, int index) {
        var commands = baseLayer.effectiveButton(serial, profile, index);
        var state = actionState(serial, index, commands);
        var list = commands == null ? List.<Command>of() : commands.getCommands();
        var by = state == null
                ? list.stream().filter(FeedbackService::hasState).findFirst() // its state is not known now
                : list.stream().filter(c -> actionState(serial, index, new Commands(List.of(c), null)) != null).findFirst();
        return by.map(c -> new OutputDefaultDto(OutputDefaultDto.Output.light, By.action, c, c instanceof StateReadable r ? r.stateSource() : null,
                         state == null ? null : state ? "on" : "off"))
                 .orElseGet(() -> new OutputDefaultDto(OutputDefaultDto.Output.light, By.pressed, null, null, null));
    }

    /** Whether an action's light follows a state once that is known: an app that isn't running is neither muted nor not. */
    private static boolean hasState(Command command) {
        return command instanceof CommandVolumeProcessMute || command instanceof CommandVolumeFocusMute
                || command instanceof StateReadable readable && readable.stateSource() != null;
    }

    private OutputDefaultDto levelDefault(String serial, Profile profile, int index) {
        var commands = baseLayer.effectiveDial(serial, profile, index);
        var readable = commands == null ? List.<Command>of()
                : commands.getCommands().stream().filter(c -> c instanceof DialAction && c instanceof LevelReadable).toList();
        var by = readable.stream().filter(c -> ((LevelReadable) c).readLevel(serial, index) != null).findFirst().or(() -> readable.stream().findFirst());
        return by.map(c -> new OutputDefaultDto(OutputDefaultDto.Output.level, By.action, c, null, percent(position(serial, profile, index, false))))
                 .orElseGet(() -> new OutputDefaultDto(OutputDefaultDto.Output.level, By.nothing, null, null, null));
    }

    private OutputDefaultDto textDefault(FeedbackOutputs out, String serial, Profile profile, Output output) {
        var kind = OutputDefaultDto.Output.text;
        if (output.controlKind() == ControlKind.segmentDisplay) {
            var blank = output.width() > 0 && output.width() <= SHORT_SEGMENTS;
            return new OutputDefaultDto(kind, blank ? By.nothing : By.time, null, null, null);
        }
        var control = attachedControl(out).orElse(output.index());
        var commands = baseLayer.effectiveDial(serial, profile, control);
        var naming = commands == null ? null
                : commands.getCommands().stream().filter(c -> c instanceof DisplayText named && named.displayText(serial, control) != null).findFirst().orElse(null);
        var by = baseLayer.activeBankName(serial, profile, control) != null ? By.bank : naming != null ? By.action : By.name;
        return new OutputDefaultDto(kind, by, naming, null, defaultText(serial, profile, control, commands));
    }

    @Nullable
    private static String percent(@Nullable Integer level) {
        return level == null ? null : Math.round(level * 100 / 255f) + "%";
    }

    private static OutputSetting.LevelSource levelSource(@Nullable OutputSetting setting) {
        return setting == null || setting.getLevel() == null ? OutputSetting.LevelSource.actions : setting.getLevel();
    }

    private String why(String serial, Profile profile, Output output) {
        var index = output.index();
        var showing = output.controlKind() == ControlKind.fader ? null : notification(serial, index).map(AlertService.Showing::alert).orElse(null);
        if (showing != null) {
            return switch (showing.trigger()) {
                case CONDITION -> "its condition " + showing.condition() + " is so";
                case MUTED -> "the state of its press action";
                default -> "a notification";
            };
        }
        var setting = outputSetting(serial, profile, index);
        return switch (output.kind()) {
            case face -> setting != null && (StringUtils.isNotBlank(setting.getIcon()) || StringUtils.isNotBlank(setting.getText())) ? "its icon or text" : "what its template gives it";
            case light -> {
                var commands = baseLayer.effectiveButton(serial, profile, index);
                if (setting != null && StringUtils.isNotBlank(setting.getCondition())) {
                    yield "no condition is so, and otherwise it is " + (ConditionText.PRESSED.equals(setting.getCondition()) ? "on while the button is held" : setting.getCondition());
                }
                yield actionState(serial, index, commands) != null && followsAction(serial, profile, index) ? "the state of its press action" : "it is on while the button is held";
            }
            case text -> setting == null || StringUtils.isBlank(setting.getText()) ? "its default text"
                    : "its text gives " + rendered(setting.getText(), textScope(serial, profile, displayControl(serial, index)));
            case level -> switch (levelSource(setting)) {
                case actions -> position(serial, profile, index, false) == null ? "its dial actions give no level"
                        : output.controlKind() == ControlKind.fader && atZero(serial, profile, index) ? MUTED_TO_ZERO : "the level of its dial actions";
                case none -> "it is set to show nothing";
                case value -> valueWhy(serial, profile, index, setting);
            };
            case meter -> setting != null && setting.isMeterValue() ? valueWhy(serial, profile, index, setting) : "an audio level";
        };
    }

    private String valueWhy(String serial, Profile profile, int index, OutputSetting setting) {
        return StringUtils.isBlank(setting.getLevelValue()) ? "its levelValue is empty"
                : "its levelValue gives " + rendered(setting.getLevelValue(), textScope(serial, profile, index));
    }

    private TemplateScope textScope(String serial, Profile profile, int control) {
        return new TemplateScope(serial, control, false, baseLayer.effectiveDial(serial, profile, control), null, null, null);
    }

    /** What a template renders, with what is wrong with it. */
    private String rendered(String template, TemplateScope scope) {
        var result = preview(template, scope);
        return "'" + result.output() + "'" + (result.error() == null ? "" : ", with an error: " + result.error())
               + (result.literalTags().isEmpty() ? "" : "; not known, so left as text: " + String.join(" ", result.literalTags()));
    }

    /** The notification control {@code index} shows now, if any. */
    private Optional<AlertService.Showing> notification(String serial, int index) {
        if (alerts == null || !alerts.isResolvable()) {
            return Optional.empty();
        }
        return alerts.get().showingOn(serial, index);
    }

    private static boolean followsFocus(@Nullable Commands commands) {
        return commands != null && commands.getCommands().stream().anyMatch(FocusDependent.class::isInstance);
    }

    /** The outputs of device {@code serial}, if it has any. */
    public Optional<FeedbackOutputs> outputsOf(String serial) {
        return outputDevices().stream().filter(o -> o.serial().equals(serial)).findFirst();
    }

    /**
     * The outputs of device {@code serial} the music visualizer shows on: in {@link LightsMode#ALL} every light, LED ring
     * and meter; in {@link LightsMode#UNASSIGNED} those that follow nothing (see {@link #follows}); in
     * {@link LightsMode#PICKED} those named in {@code picked} as {@code control:<index>}. Never a fader or a display.
     */
    public List<Output> visualizerOutputs(String serial, LightsMode mode, Set<String> picked) {
        var out = outputsOf(serial).orElse(null);
        var profile = out == null ? null : profileOf(serial).orElse(null);
        if (profile == null) {
            return List.of();
        }
        return out.outputs().stream().filter(FeedbackService::visualizable).filter(output -> switch (mode) {
            case ALL -> true;
            case PICKED -> picked.contains(controlKey(output.index()));
            case UNASSIGNED -> {
                try {
                    yield !follows(serial, profile, output);
                } catch (RuntimeException e) {
                    log.debug("Unable to tell whether {} control {} shows anything", serial, output.index(), e);
                    yield false;
                }
            }
        }).toList();
    }

    /** How the music visualizer's picks name a template device's control. */
    public static String controlKey(int index) {
        return "control:" + index;
    }

    /** The control a display's text renders for (the device's fader); any other output renders for its own control. */
    public int displayControl(String serial, int outputIndex) {
        return outputDevices().stream().filter(o -> o.serial().equals(serial)).findFirst()
                              .filter(out -> out.outputs().stream().anyMatch(o -> o.index() == outputIndex && o.kind() == FeedbackOutputs.Kind.text))
                              .flatMap(FeedbackService::attachedControl)
                              .orElse(outputIndex);
    }

    private static Optional<Integer> attachedControl(FeedbackOutputs out) {
        return out.outputs().stream().filter(o -> o.controlKind() == ControlKind.fader).findFirst()
                  .or(() -> out.outputs().stream().filter(o -> o.kind() == FeedbackOutputs.Kind.level).findFirst())
                  .map(Output::index);
    }

    @Nullable
    private OutputSetting outputSetting(String serial, Profile profile, int index) {
        var own = profile.getOutputData().get(index);
        if (own != null) {
            return own;
        }
        return baseLayer.baseLayer(serial).filter(b -> b != profile).map(b -> b.getOutputData().get(index)).orElse(null);
    }

    protected List<FeedbackOutputs> outputDevices() {
        if (midi == null || !midi.isResolvable()) {
            return List.of();
        }
        var provider = midi.get();
        return provider.feedbackDevices().stream().flatMap(serial -> provider.feedbackOutputs(serial).stream()).toList();
    }

    protected Optional<Profile> profileOf(String serial) {
        return devices.getDevice(serial).map(Device::currentProfile);
    }

    protected TemplateResult preview(String template, TemplateScope scope) {
        return templates.preview(template, scope);
    }

    protected String render(String template, TemplateScope scope) {
        return templates.render(template, scope, () -> template);
    }
}
