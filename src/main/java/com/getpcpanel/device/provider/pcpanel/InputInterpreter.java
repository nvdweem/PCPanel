package com.getpcpanel.device.provider.pcpanel;

import com.getpcpanel.device.ButtonDebouncer;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.InputCapture;
import com.getpcpanel.device.PanelTestService;

import javax.annotation.Nullable;
import com.getpcpanel.commands.DialSteps;
import com.getpcpanel.commands.DialValue;

import static com.getpcpanel.commands.Commands.hasCommands;
import static java.util.Objects.requireNonNullElse;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.context.ApplicationScoped;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.commands.SoftTakeover;
import com.getpcpanel.commands.TakeoverPendingEvent;
import com.getpcpanel.commands.curve.CurveService;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.concurrent.Debouncer;

import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;

@Log4j2
@ApplicationScoped
public final class InputInterpreter {
    private static final int MAX_DEBOUNCE_MS = 200;
    @Inject
    SaveService save;
    @Inject
    BaseLayerService baseLayer;
    @Inject
    DeviceHolder devices;
    @Inject
    Event<Object> eventBus;
    @Inject
    Debouncer debouncer;
    @Inject
    CurveService curves;
    @Inject
    SoftTakeover takeover;
    /** Null only in tests that build the interpreter by hand. */
    @Inject
    @Nullable
    PanelTestService panelTest;
    /** Null only in tests that build the interpreter by hand. */
    @Inject
    @Nullable
    Instance<InputCapture> captures;
    private final Map<ClickId, Long> lastClicks = new ConcurrentHashMap<>();
    /** Buttons pressed while they had a hold action, whose press is not decided yet. */
    private final Set<ClickId> holdArmed = new HashSet<>();
    /** Buttons whose hold actions ran during the current press. */
    private final Set<ClickId> holdFired = new HashSet<>();
    /** Buttons whose single press waits for a possible second one; true when the button has come up since. */
    private final Map<ClickId, Boolean> waitingClicks = new HashMap<>();
    /** Contact-bounce filter per button, in front of press, hold and double-click handling. */
    private final Map<ClickId, ButtonDebouncer> edgeFilters = new ConcurrentHashMap<>();

        public void onKnobRotate(@Observes DeviceCommunicationHandler.KnobRotateEvent event) {
        devices.getDevice(event.serialNum()).ifPresent(device -> {
            var value = event.value();
            device.setKnobRotation(event.knob(), value);
            if (panelTest != null && panelTest.isTesting(event.serialNum())) {
                return; // a panel test follows the controls without acting on them
            }
            if (!event.initial() && captured(c -> c.captureAnalog(event.serialNum(), event.knob(), value, event.ticks()))) {
                return;
            }
            var settings = save.getProfile(event.serialNum()).map(p -> baseLayer.effectiveKnobSetting(event.serialNum(), p, event.knob())).orElse(null);
            var dial = new DialValue(curves.calculatorFor(settings), value);
            if (event.ticks() != null) {
                dial = new DialValue(dial.settings(), value, new DialSteps(event.serialNum(), event.knob(), event.ticks()));
            }
            doDialAction(event.serialNum(), event.initial(), event.knob(), dial);
        });
    }

        public void onButtonPress(@Observes DeviceCommunicationHandler.ButtonPressEvent event) throws IOException {
        devices.getDevice(event.serialNum()).ifPresent(device -> device.setButtonPressed(event.button(), event.pressed()));
        if (panelTest != null && panelTest.isTesting(event.serialNum())) {
            return;
        }
        var id = new ClickId(event.serialNum(), event.button());
        var filter = edgeFilters.computeIfAbsent(id, k -> new ButtonDebouncer(InputInterpreter::nowMs));
        applyEdges(id, filter.onEdge(event.pressed(), debounceWindow(id)));
        scheduleEdgeTimer(id, filter);
    }

    /**
     * A button held while its device goes away never reports coming up, so its release runs here: without it
     * push-to-talk would stay on. A press still waiting to become a hold is dropped, as nothing of it has run.
     */
    public void onDisconnected(@Observes DeviceScanner.DeviceDisconnectedEvent event) {
        edgeFilters.forEach((id, filter) -> {
            if (!id.serialNum().equals(event.serialNum())) {
                return;
            }
            debouncer.cancel(new EdgeKey(id));
            if (filter.disconnect() && !dropUndecidedHold(id)) {
                doRelease(id.serialNum(), id.button());
            }
        });
    }

    private synchronized boolean dropUndecidedHold(ClickId id) {
        if (!holdArmed.remove(id)) {
            return false;
        }
        debouncer.cancel(new HoldKey(id));
        return true;
    }

    private void onEdgeTimer(ClickId id, ButtonDebouncer filter) {
        applyEdges(id, filter.onTimer());
        scheduleEdgeTimer(id, filter);
    }

    private void applyEdges(ClickId id, List<Boolean> edges) {
        for (var pressed : edges) {
            if (pressed) {
                doPress(id.serialNum(), id.button());
            } else {
                doRelease(id.serialNum(), id.button());
            }
        }
    }

    private void scheduleEdgeTimer(ClickId id, ButtonDebouncer filter) {
        var deadline = filter.nextDeadline();
        if (deadline != ButtonDebouncer.NO_DEADLINE) {
            debouncer.debounce(new EdgeKey(id), () -> onEdgeTimer(id, filter), Math.max(0, deadline - nowMs()), TimeUnit.MILLISECONDS);
        }
    }

    private int debounceWindow(ClickId id) {
        return save.getProfile(id.serialNum()).map(p -> baseLayer.effectiveKnobSetting(id.serialNum(), p, id.button()).getButtonDebounce()).map(ms -> Math.clamp(ms, 0, MAX_DEBOUNCE_MS)).orElse(50);
    }

    private static long nowMs() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    /**
     * A button with hold actions is decided when it comes up or when it has been down for {@code holdInterval},
     * whichever is first: held that long it runs its hold actions, released sooner it is an ordinary press.
     * A button without hold actions is a press the moment it goes down.
     */
    void doPress(String serialNum, int button) {
        if (captured(c -> c.capturePress(serialNum, button))) {
            return;
        }
        if (!hasHoldAction(serialNum, button)) {
            doClickAction(serialNum, button);
            return;
        }
        var id = new ClickId(serialNum, button);
        synchronized (this) {
            holdArmed.add(id);
            holdFired.remove(id);
        }
        debouncer.debounce(new HoldKey(id), () -> onHeld(id), save.get().getHoldInterval(), TimeUnit.MILLISECONDS);
    }

    void doRelease(String serialNum, int button) {
        if (captured(c -> c.captureRelease(serialNum, button))) {
            return;
        }
        var id = new ClickId(serialNum, button);
        boolean wasArmed;
        boolean held;
        synchronized (this) {
            wasArmed = holdArmed.remove(id);
            held = holdFired.remove(id);
        }
        if (wasArmed) {
            debouncer.cancel(new HoldKey(id));
            if (!held) {
                doClickAction(serialNum, button);
            }
        }
        synchronized (this) {
            if (waitingClicks.replace(id, true) != null) {
                return; // the release follows the press, or is part of the double press
            }
        }
        doReleaseAction(serialNum, button);
    }

    private boolean captured(Predicate<InputCapture> takes) {
        if (captures == null) {
            return false;
        }
        for (var capture : captures) {
            if (takes.test(capture)) {
                return true;
            }
        }
        return false;
    }

    private void onHeld(ClickId id) {
        synchronized (this) {
            if (!holdArmed.remove(id)) {
                return; // released in the meantime
            }
            holdFired.add(id);
        }
        save.getProfile(id.serialNum())
            .map(p -> baseLayer.effectiveHoldButton(id.serialNum(), p, id.button()))
            .filter(data -> hasCommands(data))
            .ifPresent(data -> eventBus.fire(new PCPanelControlEvent(id.serialNum(), id.button(), data, false, null, PCPanelControlEvent.Source.HOLD)));
    }

    private boolean hasHoldAction(String serialNum, int button) {
        return save.getProfile(serialNum).map(p -> baseLayer.effectiveHoldButton(serialNum, p, button)).filter(d -> hasCommands(d)).isPresent();
    }

    /**
     * Fires the button's release commands on button-up (push-to-talk). Release has no double-click
     * notion, so it dispatches directly rather than through the click/debounce path.
     */
    private void doReleaseAction(String serialNum, int button) {
        save.getProfile(serialNum)
            .map(p -> baseLayer.effectiveReleaseButton(serialNum, p, button))
            .filter(data -> hasCommands(data))
            .ifPresent(data -> eventBus.fire(new PCPanelControlEvent(serialNum, button, data, false, null, PCPanelControlEvent.Source.RELEASE)));
    }

    private void doDialAction(String serialNum, boolean initial, int knob, DialValue v) {
        save.getProfile(serialNum)
            .map(p -> baseLayer.effectiveDial(serialNum, p, knob))
            .filter(Commands::hasCommands)
            .ifPresent(data -> {
                // steps move a level from where it is, so they never jump and "no volume jumps" has nothing to hold back
                var result = v.steps() != null ? new SoftTakeover.Result(data, null) : takeover.filter(serialNum, knob, data, v, initial);
                if (hasCommands(result.allowed())) {
                    eventBus.fire(new PCPanelControlEvent(serialNum, knob, result.allowed(), initial, v, PCPanelControlEvent.Source.DIAL));
                }
                if (result.waiting() != null) {
                    var control = new PCPanelControlEvent(serialNum, knob, data, initial, v, PCPanelControlEvent.Source.DIAL);
                    eventBus.fire(new TakeoverPendingEvent(control, result.waiting().position()));
                }
            });
    }

    void doClickAction(String serialNum, int button) {
        // Double-click detection only matters when the button actually has a double-click action bound. For a plain
        // button (the common case - e.g. a mute/toggle) the debounce only added latency and, worse, a second press
        // that landed within the interval was reclassified as a double-click and dropped, leaving toggles stuck on
        // their first state (#72). Fire those immediately so every press toggles reliably.
        if (!hasDblClickAction(serialNum, button)) {
            eventBus.fire(new ButtonClickEvent(serialNum, button, false));
            return;
        }
        var clickId = new ClickId(serialNum, button);
        var timeDiff = System.currentTimeMillis() - lastClicks.getOrDefault(clickId, 0L);
        determineClick(clickId, timeDiff);
    }

    private boolean hasDblClickAction(String serialNum, int button) {
        return save.getProfile(serialNum).map(p -> baseLayer.effectiveDblButton(serialNum, p, button)).filter(d -> hasCommands(d)).isPresent();
    }

    private void determineClick(ClickId clickId, long timeDiff) {
        long debounceTime = requireNonNullElse(save.get().getDblClickInterval(), 500L);
        var isDblClick = timeDiff < debounceTime;

        if (isDblClick) {
            synchronized (this) {
                waitingClicks.remove(clickId);
            }
            debouncer.cancel(clickId);
            eventBus.fire(new ButtonClickEvent(clickId.serialNum(), clickId.button(), true));
            lastClicks.remove(clickId);
            return;
        }

        lastClicks.put(clickId, System.currentTimeMillis());
        if (save.get().isPreventClickWhenDblClick()) {
            synchronized (this) {
                waitingClicks.put(clickId, false);
            }
            debouncer.debounce(clickId, () -> onSingleClick(clickId), debounceTime, TimeUnit.MILLISECONDS);
        } else {
            eventBus.fire(new ButtonClickEvent(clickId.serialNum(), clickId.button(), false));
        }
    }

    /**
     * No second press came: runs the press that waited, and then the release if the button is up already, so
     * push-to-talk ends off. Under the lock, so a button that comes up right now has its release after the press.
     */
    private synchronized void onSingleClick(ClickId id) {
        var released = waitingClicks.remove(id);
        if (released == null) {
            return; // it became a double press in the meantime
        }
        eventBus.fire(new ButtonClickEvent(id.serialNum(), id.button(), false));
        if (released) {
            doReleaseAction(id.serialNum(), id.button());
        }
    }

        public void onButtonPress(@Observes ButtonClickEvent event) {
        save.getProfile(event.serialNum()).ifPresent(profile -> {
            var click = baseLayer.effectiveButton(event.serialNum(), profile, event.button());
            var dblClick = baseLayer.effectiveDblButton(event.serialNum(), profile, event.button());

            if (event.dblClick() && hasCommands(dblClick)) {
                eventBus.fire(new PCPanelControlEvent(event.serialNum(), event.button(), dblClick, false, null, PCPanelControlEvent.Source.PRESS));
            } else if (!event.dblClick() && hasCommands(click)) {
                eventBus.fire(new PCPanelControlEvent(event.serialNum(), event.button(), click, false, null, PCPanelControlEvent.Source.PRESS));
            }
        });
    }

    private record ClickId(String serialNum, int button) {
    }

    private record HoldKey(ClickId id) {
    }

    private record EdgeKey(ClickId id) {
    }
}
