package com.getpcpanel.alerts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.feedback.FeedbackRefreshEvent;
import com.getpcpanel.device.lightshow.LightShow.Layout;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.ProfileSwitchedEvent;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.SaveService.SaveEvent;
import com.getpcpanel.profile.WindowFocusChangedEvent;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;
import com.getpcpanel.profile.dto.NotificationShow;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig.SINGLE_SLIDER_LABEL_MODE;
import com.getpcpanel.integration.discord.DiscordSpeakingEvent;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig.SINGLE_KNOB_MODE;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig.SINGLE_LOGO_MODE;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig.SINGLE_SLIDER_MODE;
import com.getpcpanel.rest.EventBroadcaster.VisualColorsChangedEvent;
import com.getpcpanel.sleepdetection.PanelsDarkEvent;
import com.getpcpanel.sleepdetection.SleepDetector;
import com.getpcpanel.util.coloroverride.ColorOverrideHolder;
import com.getpcpanel.util.coloroverride.IOverrideColorProvider;
import com.getpcpanel.util.coloroverride.IOverrideColorProviderProvider;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.Startup;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Notifications per control ({@link com.getpcpanel.profile.dto.NotificationAlert}): a knob, slider or the logo lights up,
 * blinks or pulses while an app flashes its taskbar button, shows a notification, uses the microphone or has a window
 * title that matches, or for a few seconds on request ({@link #preview}). Each device's controls have their own, those
 * of its current profile above those of every profile ({@link #placed}); a control shows the top one that is active, or
 * each in turn ({@link NotificationShow}). On a PCPanel they show as a color override above the mute colors, at the
 * notification's own brightness when it has one; on a device drawn from a template, a light goes on or blinks and a
 * display shows the notification's text ({@link #showingOn}, read by the feedback service); over whole-panel lighting {@link AlertLighting} draws that lighting as
 * per-control frames while an alert is lit, so the override shows there too. Nothing is sent to a panel while the panels
 * are dark ({@link PanelsDarkEvent}), except, with {@code Save.notificationLightsWhileLocked} on and the PC awake, the
 * sleep detector's dark frame with the lit lights on it ({@link SleepDetector#showDarkFrame}); nor once the app shuts
 * down.
 *
 * <p>Window titles are read on a thread of their own, once a second while a window-title light is switched on, so a
 * slow look at the windows never holds up a blink or pulse.
 */
@Log4j2
@Startup
@Priority(50)
@ApplicationScoped
public class AlertService implements IOverrideColorProviderProvider {
    /** How often a pulsing light's colors go to the UI at most (the panel itself gets every frame). */
    private static final long PULSE_UI_MS = 200;
    private static final long PREVIEW_MS = 5_000;
    private static final long MIC_POLL_MS = 1_000;
    private static final long NOTIFICATION_POLL_MS = 2_000;
    private static final long TITLE_POLL_MS = 1_000;
    /** How often the conditions are worked out while there are any. */
    private static final long CONDITION_POLL_MS = 250;
    /** What {@link #tick} returns when nothing can light up until a save, preview or flash wakes the thread. */
    static final long UNTIL_WOKEN = -1;

    @Inject SaveService save;
    @Inject DeviceHolder devices;
    @Inject MicUsage micUsage;
    @Inject NotificationWatch notificationWatch;
    @Inject WindowTitles windowTitles;
    @Inject AlertLighting alertLighting;
    @Inject SleepDetector sleep;
    @Inject BaseLayerService baseLayer;
    @Inject ConditionStates conditionStates;
    @Inject ConditionLights conditionLights;
    @Inject Event<VisualColorsChangedEvent> visualColorsChanged;
    @Inject Event<AlertsLitEvent> alertsLit;
    @Inject Event<FeedbackRefreshEvent> feedbackRefresh;

    private final AlertState state = new AlertState();
    private final ColorOverrideHolder holder = new ColorOverrideHolder();
    private volatile boolean running;
    private volatile boolean dark;
    /** While {@link #dark}, whether the PC is awake (locked or screens off, not asleep). */
    private volatile boolean awake = true;
    private volatile boolean shutDown;
    /** Held for a whole tick, so the shutdown observer can wait for one in progress. */
    private final Object ticking = new Object();
    @Nullable private volatile Thread thread;
    @Nullable private volatile Thread titleThread;
    /** The last failure reading window titles, reported once at warning level; null after a good read. */
    @Nullable String titleFailure;
    private long micPolledAt;
    private long notificationsPolledAt;
    private long conditionsPolledAt;
    /** What is muted, or the list, may have changed since the conditions were last worked out. */
    private volatile boolean statesDirty = true;
    private Map<String, String> shown = Map.of();
    private Map<String, Integer> shownBrightness = Map.of();
    private volatile Set<Integer> shownIndexes = Set.of();
    private Set<Integer> shownWaiting = Set.of();
    /** The notifications in the order {@link AlertState} has them, as last placed. */
    private volatile List<NotificationAlert> placedAlerts = List.of();
    /** Per {@code serial|control:<index>} of a template device, the position of the notification it shows. */
    private volatile Map<String, Integer> templateShown = Map.of();
    /** What each of those notifications gives a display's text; only the thread that ticks touches it. */
    private Map<String, NotificationVars> templateVars = Map.of();
    /** Per device serial, when the UI was last told its colors changed. */
    private final Map<String, Long> uiNotifiedAt = new HashMap<>();

    @PostConstruct
    void start() {
        running = true;
        thread = new Thread(this::run, "notification-lights");
        thread.setDaemon(true);
        thread.start();
        titleThread = new Thread(this::pollTitles, "notification-lights-titles");
        titleThread.setDaemon(true);
        titleThread.start();
    }

    @PreDestroy
    void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
        if (titleThread != null) {
            titleThread.interrupt();
        }
    }

    /**
     * While the panels are dark the overrides still follow the alerts and the wake relight shows them; meanwhile only a
     * dark frame is sent, when they show on dark panels.
     */
    void onPanelsDark(@Observes PanelsDarkEvent event) {
        awake = event.awake();
        dark = event.dark();
    }

    /** Before the lights-off at shutdown ({@code SleepDetector}): waits for a tick in progress, then sends nothing more. */
    void onShutdown(@Observes @Priority(1) ShutdownEvent event) {
        synchronized (ticking) {
            shutDown = true;
        }
        stop();
    }

    @Override
    public IOverrideColorProvider getOverrideColorProvider() {
        return holder;
    }

    @Override
    public boolean showsWhileDark() {
        return save.get().isNotificationLightsWhileLocked();
    }

    void onFlash(@Observes TaskbarFlashEvent event) {
        configure();
        state.onFlash(event.exe(), System.currentTimeMillis());
        wake(thread);
    }

    void onFlashEnded(@Observes TaskbarFlashEndedEvent event) {
        state.onFlashEnded(event.exe());
        wake(thread);
    }

    void onFocus(@Observes WindowFocusChangedEvent event) {
        state.onFocus(event.application());
        wake(thread);
    }

    /** A save may add, change or remove alerts: takes them in, then has the lights brought up to date. */
    void onSave(@Observes SaveEvent event) {
        configure();
        wake(thread);
    }

    /** Another profile shows other notifications. */
    void onProfileSwitched(@Observes ProfileSwitchedEvent event) {
        configure();
        wake(thread);
    }

    /**
     * Takes in the notifications of every device's current profile, and wakes the titles thread when they changed, so it
     * starts or stops reading titles. The state changes first, so the woken thread sees the new alerts.
     */
    private void configure() {
        var placed = placed(save.get());
        state.configureShows(placed.shows());
        placedAlerts = placed.alerts();
        if (state.configure(placed.alerts())) {
            statesDirty = true;
            wake(titleThread);
        }
    }

    /** Every notification on its device and control, in order of priority, with how each control shows them. */
    record Placed(List<NotificationAlert> alerts, Map<String, NotificationShow> shows) {
    }

    /**
     * The lines of each device's controls ({@link ControlConditions}), each with {@code target} =
     * {@code <serial>|<control>}. Anything but a colored light goes from one to the next at once.
     */
    static Placed placed(Save save) {
        var alerts = new ArrayList<NotificationAlert>();
        var shows = new HashMap<String, NotificationShow>();
        save.getDevices().forEach((serial, deviceSave) -> {
            var profile = deviceSave.getProfile(deviceSave.getCurrentProfileName()).or(() -> deviceSave.getProfiles().stream().findFirst()).orElse(null);
            var base = deviceSave.getProfiles().stream().filter(Profile::isBaseLayer).findFirst().orElse(null);
            var controls = new LinkedHashSet<String>();
            if (deviceSave.getNotifications() != null) {
                controls.addAll(deviceSave.getNotifications().keySet());
            }
            for (var p : new Profile[] { profile, base }) {
                if (p != null) {
                    controls.addAll(p.getNotifications().keySet());
                }
            }
            if (profile != null) {
                controls.addAll(ControlConditions.coloredControls(profile));
            }
            for (var control : controls) {
                var target = target(serial, control);
                var lines = ControlConditions.of(serial, deviceSave, profile, base, control);
                lines.forEach(alert -> alerts.add(alert.withTarget(target)));
                var show = deviceSave.notificationShowOf(control);
                if (!lines.isEmpty()) {
                    shows.put(target, templateIndex(control) < 0 ? show : new NotificationShow(show.allInTurn(), show.turnSeconds(), true));
                }
            }
        });
        return new Placed(List.copyOf(alerts), Map.copyOf(shows));
    }

    /** The target of {@code control} on device {@code serial}. */
    static String target(String serial, String control) {
        return serial + "|" + control;
    }

    /** The index of {@code control:<index>}, or -1. */
    public static int templateIndex(String control) {
        if (!control.startsWith(TEMPLATE_CONTROL)) {
            return -1;
        }
        try {
            return Integer.parseInt(control.substring(TEMPLATE_CONTROL.length()));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** How a control of a device drawn from a template is named in its notifications. */
    public static final String TEMPLATE_CONTROL = "control:";

    /**
     * The notification control {@code index} of template device {@code serial} shows now, with what it can show in its
     * text; empty while it shows none.
     */
    public Optional<Showing> showingOn(String serial, int index) {
        var position = templateShown.get(target(serial, TEMPLATE_CONTROL + index));
        var alerts = placedAlerts;
        if (position == null || position >= alerts.size()) {
            return Optional.empty();
        }
        return Optional.of(new Showing(alerts.get(position), state.vars(position), state.effect(position)));
    }

    /** The line that {@code control} ({@code knob:0}, {@code logo}, {@code control:4}) of device {@code serial} shows now; its top one when they take turns. */
    public Optional<NotificationAlert> showing(String serial, String control) {
        var target = target(serial, control);
        var alerts = placedAlerts;
        return shownIndexes.stream().sorted().filter(i -> i < alerts.size()).map(alerts::get).filter(a -> target.equals(a.target())).findFirst();
    }

    /** Whether control {@code index} of template device {@code serial} has a list, rather than just following its action. */
    public boolean hasList(String serial, int index) {
        var target = target(serial, TEMPLATE_CONTROL + index);
        return placedAlerts.stream().anyMatch(a -> target.equals(a.target()) && !(a.trigger() == AlertTrigger.MUTED && a.disabled()));
    }

    /** Whether control {@code index} of template device {@code serial} has a condition that is on. */
    public boolean hasConditions(String serial, int index) {
        var target = target(serial, TEMPLATE_CONTROL + index);
        return placedAlerts.stream().anyMatch(a -> target.equals(a.target()) && a.trigger() == AlertTrigger.CONDITION && !a.disabled());
    }

    /** What is muted may have changed, so "Is muted" lines have to be looked at again. */
    public void statesChanged() {
        statesDirty = true;
        wake(thread);
    }

    /** A light for someone talking comes on at once rather than at the next look at the conditions. */
    void onSpeaking(@Observes DiscordSpeakingEvent event) {
        if (state.hasTrigger(AlertTrigger.CONDITION)) {
            statesChanged();
        }
    }

    /** A line a control shows, with what it can show in a display's text and how a light shows it. */
    public record Showing(NotificationAlert alert, NotificationVars vars, AlertEffect effect) {
    }

    /** What the notification with {@code id} can show in a display's text now, for the text editor's preview. */
    public NotificationVars varsOf(String id) {
        var alerts = placedAlerts;
        for (var i = 0; i < alerts.size(); i++) {
            if (id.equals(alerts.get(i).id())) {
                return state.vars(i);
            }
        }
        return NotificationVars.NONE;
    }

    private static void wake(@Nullable Thread t) {
        if (t != null) {
            LockSupport.unpark(t);
        }
    }

    /** Notification senders seen, for picking an alert's source. */
    public Set<String> notificationSources() {
        return notificationWatch.sources();
    }

    /** Shows the saved notification at position {@code index} (see {@link #placed}) for a few seconds; false when there is none. */
    public boolean preview(int index) {
        configure();
        if (index < 0 || index >= placedAlerts.size()) {
            return false;
        }
        state.preview(index, System.currentTimeMillis() + PREVIEW_MS);
        wake(thread); // show it now rather than at the next tick
        return true;
    }

    /** Shows the saved notification named {@code id} for a few seconds, on its device's current profile; false when there is none. */
    public boolean preview(String id) {
        configure();
        var alerts = placedAlerts;
        for (var i = 0; i < alerts.size(); i++) {
            if (id.equals(alerts.get(i).id())) {
                return preview(i);
            }
        }
        return false;
    }

    private void run() {
        while (running) {
            var wait = AlertState.TICK_MS;
            try {
                wait = tick(System.currentTimeMillis());
            } catch (Throwable t) {
                log.warn("Notification lights failed to update", t);
            }
            if (wait == UNTIL_WOKEN) {
                LockSupport.park();
            } else {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(wait));
            }
        }
    }

    /** Whether a switched-on alert waits for this. */
    public boolean waitsFor(AlertTrigger trigger) {
        return state.hasTrigger(trigger);
    }

    private void pollTitles() {
        var reading = false;
        while (running) {
            reading = pollTitlesOnce(reading);
            if (state.hasTrigger(AlertTrigger.WINDOW_TITLE)) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(TITLE_POLL_MS));
            } else {
                LockSupport.park(); // until the alerts change
            }
        }
    }

    /**
     * Reads the window titles while a window-title light is switched on, and lets go once none is. A failure is
     * logged, at warning level once per distinct failure; nothing is thrown. Returns whether titles are being read.
     */
    boolean pollTitlesOnce(boolean reading) {
        try {
            if (state.hasTrigger(AlertTrigger.WINDOW_TITLE)) {
                state.onTitles(windowTitles.titles(), System.currentTimeMillis());
                titleFailure = null;
                return true;
            }
            if (reading) {
                windowTitles.release();
            }
            return false;
        } catch (Throwable t) {
            if (t.toString().equals(titleFailure)) {
                log.debug("Unable to read window titles for notification lights", t);
            } else {
                titleFailure = t.toString();
                log.warn("Unable to read window titles for notification lights", t);
            }
            return reading || state.hasTrigger(AlertTrigger.WINDOW_TITLE);
        }
    }

    /**
     * Brings the lights up to date; returns how many milliseconds until they need it again, or {@link #UNTIL_WOKEN} when
     * no alert is switched on and none is lit.
     */
    long tick(long now) {
        synchronized (ticking) {
            return shutDown ? AlertState.TICK_MS : update(now);
        }
    }

    private long update(long now) {
        configure();
        if (now - micPolledAt >= MIC_POLL_MS) {
            micPolledAt = now;
            state.onMicUsers(state.hasTrigger(AlertTrigger.MIC_IN_USE) ? micUsage.appsUsingMic() : Set.of(), now);
        }
        if (now - notificationsPolledAt >= NOTIFICATION_POLL_MS) {
            notificationsPolledAt = now;
            if (state.hasTrigger(AlertTrigger.NOTIFICATION)) {
                state.onNotificationInfo(notificationWatch.notifications(), now);
            } else {
                state.forgetNotifications();
            }
        }
        lookAtStates(now);
        var frame = state.frame(now);
        var alerts = placedAlerts;
        if (!frame.showing().equals(shownIndexes) || !frame.waiting().equals(shownWaiting)) {
            shownIndexes = frame.showing();
            shownWaiting = frame.waiting();
            alertsLit.fire(new AlertsLitEvent(ids(alerts, frame.showing()), ids(alerts, frame.waiting())));
        }
        showOnTemplateDevices(alerts, frame.indexes());
        var lit = frame.colors();
        var brightness = frame.brightness();
        var litChanged = !lit.equals(shown) || !brightness.equals(shownBrightness);
        shown = lit;
        shownBrightness = brightness;
        var serials = new HashSet<String>();
        var byNotification = targetsOf(alerts, frame.indexes(), true);
        var byCondition = targetsOf(alerts, frame.indexes(), false);
        for (var device : devices.all()) {
            var serial = device.getSerialNumber();
            serials.add(serial);
            var changed = litChanged && apply(holder, device, ofDevice(serial, only(lit, byNotification)), ofDevice(serial, brightness));
            changed |= litChanged && apply(conditionLights.holder(), device, ofDevice(serial, only(lit, byCondition)), ofDevice(serial, brightness));
            try {
                alertLighting.update(device, litOn(device, ofDevice(serial, byNotification)));
            } catch (Exception e) {
                log.debug("Unable to draw notification lights over the lighting of {}", device.getSerialNumber(), e);
            }
            if (changed) {
                relight(device, now, frame.pulsing());
            }
        }
        alertLighting.retain(serials);
        return !state.anyEnabled() && state.still(frame, now) ? UNTIL_WOKEN : frame.nextTickMs();
    }

    /** Works out the conditions a few times a second, and what is muted when it changed (a MIDI light's action also in between). */
    private void lookAtStates(long now) {
        var dirty = statesDirty;
        if (!dirty && now - conditionsPolledAt < CONDITION_POLL_MS) {
            return;
        }
        statesDirty = false;
        conditionsPolledAt = now;
        var alerts = placedAlerts;
        if (dirty || alerts.stream().anyMatch(a -> a.trigger() == AlertTrigger.MUTED && a.target() != null && a.target().contains("|" + TEMPLATE_CONTROL))) {
            state.onStates(AlertTrigger.MUTED, conditionStates.lit(alerts, AlertTrigger.MUTED), now);
        }
        if (dirty || state.hasTrigger(AlertTrigger.CONDITION)) {
            state.onStates(AlertTrigger.CONDITION, conditionStates.lit(alerts, AlertTrigger.CONDITION), now);
        }
    }

    /** The targets that show a notification, or else a condition. */
    private static Set<String> targetsOf(List<NotificationAlert> alerts, Set<Integer> indexes, boolean notification) {
        return indexes.stream().filter(i -> i < alerts.size()).map(alerts::get).filter(a -> a.isNotification() == notification)
                      .map(NotificationAlert::target).filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
    }

    private static Map<String, String> only(Map<String, String> byTarget, Set<String> targets) {
        var result = new HashMap<>(byTarget);
        result.keySet().retainAll(targets);
        return result;
    }

    /** The ids of the notifications at {@code indexes}, in order. */
    private static List<String> ids(List<NotificationAlert> alerts, Set<Integer> indexes) {
        return indexes.stream().sorted().filter(i -> i < alerts.size()).map(i -> alerts.get(i).id()).filter(Objects::nonNull).toList();
    }

    /** Keeps which notification each control of a template device shows, and has a device whose controls changed show it. */
    private void showOnTemplateDevices(List<NotificationAlert> alerts, Set<Integer> indexes) {
        var next = new HashMap<String, Integer>();
        for (var i : indexes) {
            var target = i < alerts.size() ? alerts.get(i).target() : null;
            if (target != null && target.contains("|" + TEMPLATE_CONTROL)) {
                next.put(target, i);
            }
        }
        var vars = new HashMap<String, NotificationVars>();
        next.forEach((target, i) -> vars.put(target, state.vars(i)));
        var previous = templateShown;
        var previousVars = templateVars;
        if (next.equals(previous) && vars.equals(previousVars)) {
            return;
        }
        templateShown = Map.copyOf(next);
        templateVars = vars;
        var changed = new HashSet<String>();
        next.forEach((target, i) -> {
            if (!i.equals(previous.get(target)) || !Objects.equals(vars.get(target), previousVars.get(target))) {
                changed.add(StringUtils.substringBefore(target, "|"));
            }
        });
        previous.forEach((target, i) -> {
            if (!next.containsKey(target)) {
                changed.add(StringUtils.substringBefore(target, "|"));
            }
        });
        changed.forEach(serial -> feedbackRefresh.fire(new FeedbackRefreshEvent(serial)));
    }

    /** The entries of {@code byTarget} for device {@code serial}, by control. */
    static <V> Map<String, V> ofDevice(String serial, Map<String, V> byTarget) {
        var prefix = serial + "|";
        var result = new HashMap<String, V>();
        byTarget.forEach((target, v) -> {
            if (target.startsWith(prefix)) {
                result.put(target.substring(prefix.length()), v);
            }
        });
        return result;
    }

    /** The controls of {@code targets} on device {@code serial}. */
    static Set<String> ofDevice(String serial, Set<String> targets) {
        var prefix = serial + "|";
        return targets.stream().filter(t -> t.startsWith(prefix)).map(t -> t.substring(prefix.length())).collect(Collectors.toUnmodifiableSet());
    }

    /** Whether one of {@code targets} is a light {@code device} has. */
    static boolean litOn(Device device, Set<String> targets) {
        if (targets.isEmpty()) {
            return false;
        }
        var layout = Layout.of(device.descriptor());
        var type = device.deviceType();
        for (var target : targets) {
            if ("logo".equals(target) ? type != null && type.isHasLogoLed() : lightIndexIn(target, "knob:", layout.knobs()) || lightIndexIn(target, "slider:", layout.sliders())) {
                return true;
            }
        }
        return false;
    }

    private static boolean lightIndexIn(String target, String prefix, int count) {
        if (!target.startsWith(prefix)) {
            return false;
        }
        try {
            var i = Integer.parseInt(target.substring(prefix.length()));
            return i >= 0 && i < count;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * Sets this device's overrides to {@code lit}, each light at its alert's own brightness when {@code brightness} has
     * one for it; returns whether anything changed.
     */
    private boolean apply(ColorOverrideHolder holder, Device device, Map<String, String> lit, Map<String, Integer> brightness) {
        var serial = device.getSerialNumber();
        var changed = false;
        var knobs = device.descriptor().analogInputs().size();
        var lighting = baseLayer.effectiveLighting(serial, device.lightingConfig());
        for (var i = 0; i < knobs; i++) {
            changed |= setDial(holder, serial, i, lit.get("knob:" + i), brightness.get("knob:" + i));
            changed |= setSlider(holder, serial, i, lit.get("slider:" + i), brightness.get("slider:" + i));
            changed |= setLabel(holder, serial, i, labelFollows(lighting, i) ? lit.get("slider:" + i) : null, brightness.get("slider:" + i));
        }
        var logo = lit.get("logo");
        var logoBrightness = brightness.get("logo");
        var current = holder.getLogoOverride(serial);
        if (!Objects.equals(current.map(SingleLogoLightingConfig::getColor).orElse(null), logo)
                || !Objects.equals(current.map(SingleLogoLightingConfig::getOverrideBrightness).orElse(null), logo == null ? null : logoBrightness)) {
            holder.setLogoOverride(serial, logo == null ? null : new SingleLogoLightingConfig().setMode(SINGLE_LOGO_MODE.STATIC).setColor(logo).setOverrideBrightness(logoBrightness));
            changed = true;
        }
        return changed;
    }

    private static boolean setDial(ColorOverrideHolder holder, String serial, int idx, @Nullable String color, @Nullable Integer brightness) {
        var current = holder.getDialOverride(serial, idx);
        if (Objects.equals(current.map(SingleKnobLightingConfig::getColor1).orElse(null), color)
                && Objects.equals(current.map(SingleKnobLightingConfig::getOverrideBrightness).orElse(null), color == null ? null : brightness)) {
            return false;
        }
        holder.setDialOverride(serial, idx, color == null ? null
                : new SingleKnobLightingConfig().setMode(SINGLE_KNOB_MODE.STATIC).setColor1(color).setOverrideBrightness(brightness));
        return true;
    }

    private static boolean setSlider(ColorOverrideHolder holder, String serial, int idx, @Nullable String color, @Nullable Integer brightness) {
        var current = holder.getSliderOverride(serial, idx);
        if (Objects.equals(current.map(SingleSliderLightingConfig::getColor1).orElse(null), color)
                && Objects.equals(current.map(SingleSliderLightingConfig::getOverrideBrightness).orElse(null), color == null ? null : brightness)) {
            return false;
        }
        holder.setSliderOverride(serial, idx, color == null ? null
                : new SingleSliderLightingConfig().setMode(SINGLE_SLIDER_MODE.STATIC).setColor1(color).setOverrideBrightness(brightness));
        return true;
    }

    /** Whether slider {@code i}'s label shows what the slider shows, and so also what a condition makes of it. */
    private static boolean labelFollows(@Nullable LightingConfig lighting, int i) {
        return lighting != null && lighting.lightingMode() == LightingMode.CUSTOM && i < lighting.sliderLabelConfigs().length && i < lighting.sliderConfigs().length
                && lighting.sliderLabelConfigs()[i].follows(lighting.sliderConfigs()[i]);
    }

    private static boolean setLabel(ColorOverrideHolder holder, String serial, int idx, @Nullable String color, @Nullable Integer brightness) {
        var current = holder.getSliderLabelOverride(serial, idx);
        if (Objects.equals(current.map(SingleSliderLabelLightingConfig::getColor).orElse(null), color)
                && Objects.equals(current.map(SingleSliderLabelLightingConfig::getOverrideBrightness).orElse(null), color == null ? null : brightness)) {
            return false;
        }
        holder.setSliderLabelOverride(serial, idx, color == null ? null
                : new SingleSliderLabelLightingConfig().setMode(SINGLE_SLIDER_LABEL_MODE.STATIC).setColor(color).setOverrideBrightness(brightness));
        return true;
    }

    /**
     * Sends the lights to the panel and tells the UI. While a light pulses the panel gets every frame but the UI
     * at most every {@link #PULSE_UI_MS}; the frame that ends the pulse always reaches it. While the panels are dark
     * only the dark frame is sent, and only while they show on dark panels.
     */
    private void relight(Device device, long now, boolean pulsing) {
        if (!dark) {
            try {
                device.relight();
            } catch (Exception e) {
                log.debug("Unable to re-send notification lights for {}", device.getSerialNumber(), e);
                return;
            }
        } else if (awake && showsWhileDark()) {
            sleep.showDarkFrame(device.getSerialNumber());
        }
        var serial = device.getSerialNumber();
        var last = uiNotifiedAt.get(serial);
        if (!pulsing || last == null || now - last >= PULSE_UI_MS) {
            uiNotifiedAt.put(serial, now);
            visualColorsChanged.fire(new VisualColorsChangedEvent(serial));
        }
    }
}
