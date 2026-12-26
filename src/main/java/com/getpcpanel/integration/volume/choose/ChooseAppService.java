package com.getpcpanel.integration.volume.choose;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

import com.getpcpanel.commands.ButtonFeedbackEvent;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.IconService;
import com.getpcpanel.commands.SoftTakeover;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction.DialCommandParams;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.InputCapture;
import com.getpcpanel.device.descriptor.AnalogInputSpec;
import com.getpcpanel.integration.volume.EverythingElse;
import com.getpcpanel.integration.volume.IFocusRedirector;
import com.getpcpanel.integration.volume.command.ChooseAppMode;
import com.getpcpanel.integration.volume.command.FocusAppMode;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.AudioApp;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.picker.PickerListener;
import com.getpcpanel.picker.PickerModel;
import com.getpcpanel.picker.PickerTrace;
import com.getpcpanel.picker.PickerWindowService;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.rest.EventBroadcaster.AssignmentChangedEvent;
import com.getpcpanel.rest.EventBroadcaster.BanksChangedEvent;
import com.getpcpanel.rest.EventBroadcaster.AssignmentChangedEvent.Kinds;
import com.getpcpanel.util.concurrent.AppThreads;
import com.getpcpanel.util.concurrent.Debouncer;
import com.getpcpanel.util.image.ArgbImage;

import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Choosing the app a dial controls from the panel ({@link com.getpcpanel.integration.volume.command.CommandVolumeChooseApp}).
 *
 * <p>One choosing session runs at a time. It lists the apps with sound (playing ones first, then the dial's own apps
 * that have none right now, leaving out apps whose volume an integration such as Wave Link sets) in a picker window,
 * and while it runs it holds two of the device's controls: the dial, whose turning moves the highlight
 * ({@link ChooseAppScroll}) instead of changing a volume, and the button that opened it, whose next press chooses the
 * highlighted app. A click in the window chooses too; Esc, Cancel, going to another window, opening another session or
 * {@value #IDLE_TIMEOUT_S} s without input end it without a change. Where no window can be shown the
 * session still runs, with the overlay naming the highlighted app.
 *
 * <p>A choice rewrites the dial's actions in its device's active profile ({@link ChooseAppAssignment}) and saves, one
 * undoable step like an edit on the control page. With the action's <em>pickup</em> on, the dial then leaves the app's
 * volume alone until it reaches it ({@link SoftTakeover#requirePickup}), since choosing left the dial wherever the
 * highlight needed it. With <em>integrations</em> on, the list also offers connected integrations' levels
 * ({@link ChooseTargetSource}).
 */
@Log4j2
@ApplicationScoped
public class ChooseAppService implements InputCapture {
    static final long IDLE_TIMEOUT_S = 60;
    /** The size icons are sent to the window at: the picker's 20-pixel icons at up to 160 % scaling. */
    private static final int ICON_SIZE = 32;

    @Inject ISndCtrl sndCtrl;
    @Inject DeviceHolder devices;
    @Inject SaveService save;
    @Inject BaseLayerService baseLayer;
    @Inject PickerWindowService windows;
    @Inject SoftTakeover takeover;
    @Inject Debouncer debouncer;
    @Inject Event<Object> eventBus;
    @Inject Instance<ChooseTargetSource> sources;
    @Inject Instance<IFocusRedirector> redirectors;
    @Inject IconService icons;

    private @Nullable Session session;
    /** Buttons whose press a session took, so their release is taken too. */
    private final Set<ButtonKey> heldPresses = ConcurrentHashMap.newKeySet();
    private final Object timeoutKey = new Object();

    /**
     * How a choose-app action chooses.
     *
     * @param stepPercent  how far the dial turns per row
     * @param stepsPerRow  how many steps move one row, on a control that sends steps
     * @param pickup       whether the dial waits to reach a newly chosen target's level
     * @param integrations whether connected integrations' levels are listed besides the apps
     */
    public record Options(ChooseAppMode mode, int stepPercent, int stepsPerRow, boolean pickup, boolean integrations) {
    }

    /**
     * Opens the picker for {@code control} on device {@code serial}, run by {@code button}; when that button already
     * has a session open, chooses its highlighted app instead.
     */
    public void open(String serial, int button, int control, Options options) {
        var mode = options.mode();
        Session previous;
        synchronized (this) {
            previous = session;
        }
        if (previous != null && previous.serial.equals(serial) && previous.button == button) {
            choose(previous, previous.scroll.index());
            return;
        }
        if (previous != null) {
            end(previous);
        }
        var device = devices.getDevice(serial).orElse(null);
        var spec = device == null ? null : analog(device, control);
        if (device == null || spec == null) {
            log.warn("No dial {} on {} to choose an app for", control, serial);
            feedback(serial, button, "No dial to choose an app for");
            return;
        }
        var dial = baseLayer.effectiveDial(serial, device.currentProfile(), control);
        var targets = new ArrayList<ChooseTarget>();
        candidates(withRoles(withOwnVolume(sndCtrl.audioApps()), sndCtrl.sessionRoles()), ChooseAppAssignment.assigned(dial)).forEach(app -> targets.add(new AppTarget(app)));
        if (options.integrations()) {
            targets.addAll(integrationTargets());
        }
        if (targets.isEmpty()) {
            feedback(serial, button, "No apps with sound");
            return;
        }
        var current = -1;
        var items = new ArrayList<PickerModel.Item>();
        for (var i = 0; i < targets.size(); i++) {
            var target = targets.get(i);
            var mine = ChooseAppAssignment.assigned(dial, target);
            if (mine && current < 0) {
                current = i;
            }
            items.add(new PickerModel.Item(target.label(), target.detail(), mine));
        }
        var scroll = sendsSteps(device, control)
                ? ChooseAppScroll.stepping(targets.size(), current, options.stepsPerRow())
                : new ChooseAppScroll(targets.size(), current, device.getKnobRotation(control), options.stepPercent() / 100f);
        var created = new Session(serial, button, control, options, targets, scroll);
        synchronized (this) {
            session = created;
        }
        touch(created);
        var verb = mode == ChooseAppMode.add ? "Add or remove an app on " : "Choose the app for ";
        var model = new PickerModel(verb + spec.label(), hint(spec, control == button), items, scroll.index());
        try {
            var window = windows.open(model, created);
            synchronized (this) {
                if (session == created) {
                    created.window = window;
                    // The dial may have moved the highlight while the window started; it shows the row it opened on.
                    if (created.scroll.index() != model.highlight()) {
                        window.highlight(created.scroll.index());
                    }
                }
            }
            if (created.window == window) {
                AppThreads.named("Picker icons", true, () -> sendIcons(created, window)).start();
                return;
            }
            window.close(); // ended while it opened
        } catch (IOException | RuntimeException e) {
            log.warn("No picker window; the overlay shows the highlighted app instead", e);
            created.windowUnavailable();
        }
    }

    /**
     * {@code apps} without those whose volume an integration sets instead (an app in a Wave Link channel): their own
     * volume changes nothing that is heard. The integration's level is offered as its own row instead.
     */
    private List<AudioApp> withOwnVolume(List<AudioApp> apps) {
        return apps.stream().filter(app -> redirectors.stream().noneMatch(redirector -> manages(redirector, app))).toList();
    }

    private static boolean manages(IFocusRedirector redirector, AudioApp app) {
        try {
            return redirector.managesFocusApp(app.name());
        } catch (RuntimeException e) {
            log.debug("Unable to ask {} about {}", redirector.getClass().getSimpleName(), app.name(), e);
            return false;
        }
    }

    /**
     * Sends each row's icon to the open window, once it shows: finding them can take a moment per app, which the
     * window does not wait for. Stops when the session ends.
     */
    private void sendIcons(Session open, PickerWindowService.Picker window) {
        for (var row = 0; row < open.targets.size(); row++) {
            synchronized (this) {
                if (session != open) {
                    return;
                }
            }
            var started = System.nanoTime();
            var icon = iconOf(open.targets.get(row));
            PickerTrace.event("app: icon of row " + row + (icon == null ? " none" : "") + " found in " + PickerTrace.since(started));
            if (icon != null) {
                window.icon(row, icon.scaledToFit(ICON_SIZE));
            }
        }
    }

    /** The icon of the dial action {@code target} would put on the dial, as the overlay shows it; null for none. */
    @Nullable
    private ArgbImage iconOf(ChooseTarget target) {
        try {
            var image = icons.getImageFrom(new Commands(List.of(target.create(DialCommandParams.DEFAULT)), null), null);
            return icons.isDefault(image) ? null : image;
        } catch (RuntimeException e) {
            log.debug("No icon for {}", target.label(), e);
            return null;
        }
    }

    /**
     * {@code apps}, each followed by one entry per process role it plays from ({@code Discord.exe|renderer}), as the App
     * volume action's app list offers them: the roles an app is known to have ({@link AppRef#knownRoles}) and those it
     * has played from ({@code roles}, by executable name).
     */
    static List<AudioApp> withRoles(List<AudioApp> apps, Map<String, List<String>> roles) {
        var result = new ArrayList<AudioApp>();
        for (var app : apps) {
            result.add(app);
            var all = new LinkedHashSet<>(AppRef.knownRoles(app.name()));
            roles.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(app.name())).forEach(entry -> all.addAll(entry.getValue()));
            all.forEach(role -> result.add(new AudioApp(app.name() + AppRef.SEPARATOR + role, app.label(), app.playing())));
        }
        return result;
    }

    /** The apps to list: those with sound, then the dial's own apps that have none right now. */
    static List<AudioApp> candidates(List<AudioApp> withSound, List<String> assigned) {
        var result = new ArrayList<>(withSound);
        for (var name : assigned) {
            if (!EverythingElse.isToken(name) && result.stream().noneMatch(app -> ChooseAppAssignment.same(app.name(), name))) {
                result.add(new AudioApp(name, AppRef.nameOf(name), false));
            }
        }
        return result;
    }

    /** The connected integrations' levels, each integration's in its own order; one failing lists none. */
    private List<ChooseTarget> integrationTargets() {
        var result = new ArrayList<ChooseTarget>();
        for (var source : sources) {
            try {
                result.addAll(source.targets());
            } catch (RuntimeException e) {
                log.warn("Unable to list the targets of {}", source.getClass().getSimpleName(), e);
            }
        }
        return result;
    }

    /** Whether choosing in replace mode swaps {@code command} out: an App volume action, or an integration's level. */
    private boolean choosable(Command command) {
        for (var source : sources) {
            if (source.owns(command)) {
                return true;
            }
        }
        return false;
    }

    private static String hint(AnalogInputSpec spec, boolean ownDial) {
        return ownDial
                ? "Turn the dial to move, press it to choose. Esc cancels."
                : "Turn " + spec.label() + " to move, press the button again to choose. Esc cancels.";
    }

    @Override
    public boolean captureAnalog(String serial, int index, int value, @Nullable Integer ticks) {
        Session current;
        boolean moved;
        synchronized (this) {
            current = session;
            if (current == null || !current.serial.equals(serial) || current.control != index) {
                return false;
            }
            moved = ticks == null ? current.scroll.move(value) : current.scroll.step(ticks);
        }
        PickerTrace.event("app: dial reading " + value + (ticks == null ? "" : ", steps " + ticks) + " -> row " + current.scroll.index() + (moved ? " (moved)" : ""));
        touch(current);
        if (moved) {
            current.showHighlight();
        }
        return true;
    }

    @Override
    public boolean capturePress(String serial, int button) {
        Session current;
        synchronized (this) {
            current = session;
            if (current == null || !current.serial.equals(serial) || current.button != button) {
                return false;
            }
        }
        heldPresses.add(new ButtonKey(serial, button));
        choose(current, current.scroll.index());
        return true;
    }

    @Override
    public boolean captureRelease(String serial, int button) {
        return heldPresses.remove(new ButtonKey(serial, button));
    }

    /** Ends {@code chosen}'s session with row {@code index} as the choice. */
    private void choose(Session chosen, int index) {
        synchronized (this) {
            if (session != chosen) {
                return;
            }
            session = null;
        }
        debouncer.cancel(timeoutKey);
        chosen.closeWindow();
        if (index < 0 || index >= chosen.targets.size()) {
            return;
        }
        var target = chosen.targets.get(index);
        try {
            assign(chosen, target);
        } catch (RuntimeException e) {
            log.error("Unable to put {} on dial {} of {}", target.label(), chosen.control, chosen.serial, e);
        }
    }

    private void assign(Session chosen, ChooseTarget target) {
        var device = devices.getDevice(chosen.serial).orElse(null);
        if (device == null) {
            return;
        }
        var before = baseLayer.effectiveDial(chosen.serial, device.currentProfile(), chosen.control);
        var result = ChooseAppAssignment.apply(before, target, chosen.options.mode(), this::choosable);
        if (result.changed()) {
            store(device, chosen.serial, chosen.control, result, target);
            if (result.action() != null && chosen.options.pickup()) {
                takeover.requirePickup(chosen.serial, chosen.control, result.action());
            }
        }
        feedback(chosen.serial, chosen.button, result.removed() ? "Removed " + target.label() : target.label());
    }

    /** Makes {@code result} the dial's actions in the running profile, and saves. */
    private void store(Device device, String serial, int control, ChooseAppAssignment.Result result, ChooseTarget target) {
        var profile = device.currentProfile();
        save.checkpoint(); // an undo step of its own, apart from what is being edited in the UI
        // into the bank the dial runs, so choosing never overwrites the actions of a bank that is not running
        var intoBank = baseLayer.setActiveBankDial(serial, profile, control, result.commands());
        if (!intoBank) {
            profile.setDialData(control, result.commands());
        }
        save.save();
        save.checkpoint();
        if (intoBank) {
            eventBus.fire(new BanksChangedEvent(serial, profile.getName(), control, profile.getBanks().get(control)));
        } else {
            eventBus.fire(new AssignmentChangedEvent(serial, profile.getName(), Kinds.dial, control, result.commands()));
        }
        log.info("Dial {} of {} {} {}", control, serial, result.removed() ? "no longer controls" : "now controls", target.label());
    }

    /**
     * Puts the app in front on dial {@code control} of device {@code serial}, or takes it off, as {@code mode} says: the
     * same change as choosing it in the picker. An app whose volume an integration sets (one in a Wave Link channel)
     * stands for that level.
     */
    public void putFocusedApp(String serial, int button, int control, FocusAppMode mode) {
        var device = devices.getDevice(serial).orElse(null);
        var spec = device == null ? null : analog(device, control);
        if (device == null || spec == null) {
            log.warn("No dial {} on {} to put the focused app on", control, serial);
            feedback(serial, button, "No dial to put the app on");
            return;
        }
        var focused = sndCtrl.focusedApp();
        if (focused == null) {
            feedback(serial, button, "No app in front");
            return;
        }
        var before = baseLayer.effectiveDial(serial, device.currentProfile(), control);
        var target = targetOf(focused, before);
        var result = ChooseAppAssignment.apply(before, target, mode, this::choosable);
        if (result.changed()) {
            store(device, serial, control, result, target);
        }
        var text = switch (mode) {
            case replace -> spec.label() + ": " + target.label();
            case remove -> result.changed() ? "Removed " + target.label() : target.label() + " is not on " + spec.label();
            case add, toggle -> result.removed() ? "Removed " + target.label() : "Added " + target.label();
        };
        if (button >= 0) {
            eventBus.fire(new ButtonFeedbackEvent(serial, button, text, null, iconOf(target)));
        }
    }

    /** Whether dial {@code control} of device {@code serial} controls the app in front, or the integration's level that stands for it. */
    public boolean isFocusedAppOn(String serial, int control) {
        var device = devices.getDevice(serial).orElse(null);
        var dial = device == null ? null : baseLayer.effectiveDial(serial, device.currentProfile(), control);
        if (!Commands.hasCommands(dial)) {
            return false;
        }
        var focused = sndCtrl.focusedApp();
        return focused != null && ChooseAppAssignment.assigned(dial, targetOf(focused, dial));
    }

    /** What stands for the app in front on a dial: an integration's level for it, else the app by the name {@code dial} has for it. */
    private ChooseTarget targetOf(ISndCtrl.FocusedApp focused, @Nullable Commands dial) {
        for (var source : sources) {
            try {
                var level = source.levelOf(focused.app().name());
                if (level != null) {
                    return level;
                }
            } catch (RuntimeException e) {
                log.debug("Unable to ask {} about {}", source.getClass().getSimpleName(), focused.app().name(), e);
            }
        }
        return new AppTarget(named(focused, ChooseAppAssignment.assigned(dial)));
    }

    /** The focused app, by the name it has among {@code assigned} when it is one of those. */
    static AudioApp named(ISndCtrl.FocusedApp focused, List<String> assigned) {
        var app = focused.app();
        return assigned.stream().filter(name -> ChooseAppAssignment.contains(focused.names(), name)).findFirst()
                       .map(name -> new AudioApp(name, app.label(), app.playing())).orElse(app);
    }

    /** Ends {@code ended}'s session without a choice. */
    private void end(Session ended) {
        synchronized (this) {
            if (session != ended) {
                return;
            }
            session = null;
        }
        debouncer.cancel(timeoutKey);
        ended.closeWindow();
    }

    private void touch(Session active) {
        debouncer.debounce(timeoutKey, () -> {
            log.debug("Choosing an app timed out");
            end(active);
        }, IDLE_TIMEOUT_S, TimeUnit.SECONDS);
    }

    void onShutdown(@Observes ShutdownEvent event) {
        Session open;
        synchronized (this) {
            open = session;
        }
        if (open != null) {
            end(open);
        }
    }

    private void feedback(String serial, int button, String text) {
        if (button >= 0) {
            eventBus.fire(new ButtonFeedbackEvent(serial, button, text, null));
        }
    }

    @Nullable
    private static AnalogInputSpec analog(Device device, int index) {
        return device.descriptor().analogInputs().stream().filter(a -> a.index() == index).findFirst().orElse(null);
    }

    /** Whether the control turns in steps, without a position of its own (a jog wheel). */
    private static boolean sendsSteps(Device device, int index) {
        var layout = device.descriptor().layout();
        return layout != null && layout.items().stream().anyMatch(item -> item.index() == index && item.steps());
    }

    private record ButtonKey(String serial, int button) {
    }

    /** One open picker: what it lists, where its highlight is, and its window. */
    private final class Session implements PickerListener {
        private final String serial;
        private final int button;
        private final int control;
        private final Options options;
        private final List<ChooseTarget> targets;
        private final ChooseAppScroll scroll;
        private volatile @Nullable PickerWindowService.Picker window;
        private volatile boolean windowless;

        Session(String serial, int button, int control, Options options, List<ChooseTarget> targets, ChooseAppScroll scroll) {
            this.serial = serial;
            this.button = button;
            this.control = control;
            this.options = options;
            this.targets = List.copyOf(targets);
            this.scroll = scroll;
        }

        void showHighlight() {
            var index = scroll.index();
            var open = window;
            if (open != null) {
                open.highlight(index);
            } else if (windowless && index >= 0 && index < targets.size()) {
                feedback(serial, button, targets.get(index).label());
            }
        }

        void closeWindow() {
            var open = window;
            window = null;
            if (open != null) {
                open.close();
            }
        }

        void windowUnavailable() {
            window = null;
            windowless = true;
            showHighlight();
        }

        @Override
        public void highlighted(int index) {
            synchronized (ChooseAppService.this) {
                if (session != this) {
                    return;
                }
                var device = devices.getDevice(serial).orElse(null);
                scroll.rebase(index, device == null ? 0 : device.getKnobRotation(control));
            }
            touch(this);
        }

        @Override
        public void chosen(int index) {
            choose(this, index);
        }

        @Override
        public void cancelled() {
            end(this);
        }

        @Override
        public void unavailable() {
            synchronized (ChooseAppService.this) {
                if (session != this) {
                    return;
                }
            }
            log.warn("No picker window could be shown; the overlay shows the highlighted app instead");
            windowUnavailable();
        }
    }
}
