package com.getpcpanel.shortcuts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.CommandDispatcher;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.commands.PCPanelControlEvent.Source;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.InputCapture;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.integration.volume.overlay.ActionTitle;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.SaveService.SaveEvent;
import com.getpcpanel.shortcuts.dto.ShortcutStateDto;
import com.getpcpanel.shortcuts.dto.ShortcutsDto;
import com.getpcpanel.util.concurrent.Debouncer;

import io.quarkus.runtime.ShutdownEvent;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Runs the actions of the user's global shortcuts. A press counts once however long the keys are held, and is always followed by
 * its release, with the actions the shortcut had when it was pressed: also when it is changed meanwhile or PCPanel closes.
 */
@Log4j2
@ApplicationScoped
public class GlobalShortcutService implements ShortcutKeys.Listener {
    /** Recording ends by itself when the page that records goes away without a word. */
    private static final long RECORDING_MAX_S = 60;
    private static final long LAST_RELEASE_MS = 1_000;

    @Inject SaveService save;
    @Inject CommandDispatcher dispatcher;
    @Inject DeviceHolder devices;
    @Inject Debouncer debouncer;
    @Inject Event<ShortcutPressEvent> presses;
    @Inject Instance<ShortcutKeys> platform;
    @Inject Instance<InputCapture> captures;

    /** @param captured the press went to something that took over the control, so its release does too */
    private record Held(String serial, KeyCombo combo, @Nullable Commands released, boolean captured) {
    }

    @Nullable private ModifierShortcuts modifiers;
    private final Map<String, Held> held = new HashMap<>();
    private Map<String, ShortcutKeys.Wanted> wanted = Map.of();
    private final Map<String, ShortcutStatus> refused = new LinkedHashMap<>();
    private final Object recordingKey = new Object();
    private boolean recording;
    private volatile String lastUsed = "";

    void onSave(@Observes SaveEvent event) {
        sync();
    }

    void onKnob(@Observes KnobRotateEvent event) {
        if (!event.initial()) {
            lastUsed = event.serialNum();
        }
    }

    void onButton(@Observes ButtonPressEvent event) {
        lastUsed = event.serialNum();
    }

    /** Before anything the release needs is closed. */
    void onShutdown(@Observes @Priority(1) ShutdownEvent event) {
        var last = releaseAll();
        try {
            last.get(LAST_RELEASE_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("The actions of a held shortcut did not finish before closing", e);
        }
    }

    @PreDestroy
    void close() {
        if (modifiers != null) {
            modifiers.close();
        }
        if (platform.isResolvable()) {
            platform.get().close();
        }
    }

    private synchronized void sync() {
        var combos = new HashSet<KeyCombo>();
        var next = new LinkedHashMap<String, ShortcutKeys.Wanted>();
        refused.clear();
        for (var shortcut : save.get().getShortcuts()) {
            var combo = KeyCombo.parse(shortcut.keys()).orElse(null);
            if (combo == null) {
                refused.put(shortcut.id(), ShortcutStatus.INCOMPLETE);
            } else if (!combos.add(combo)) {
                refused.put(shortcut.id(), ShortcutStatus.DUPLICATE);
            } else if (combo.onlyModifiers() && modifiers() == null) {
                refused.put(shortcut.id(), ShortcutStatus.NEEDS_KEY);
            } else {
                next.put(shortcut.id(), new ShortcutKeys.Wanted(shortcut.id(), combo, name(shortcut)));
            }
        }
        for (var id : List.copyOf(held.keySet())) {
            var now = next.get(id);
            if (now == null || !now.combo().equals(held.get(id).combo())) {
                released(id);
            }
        }
        if (!next.equals(wanted) && platform.isResolvable()) {
            wanted = next;
            var onlyModifiers = StreamEx.ofValues(next).partitioningBy(want -> want.combo().onlyModifiers());
            platform.get().apply(onlyModifiers.get(false), this);
            if (modifiers != null) {
                modifiers.apply(onlyModifiers.get(true));
            }
        }
    }

    /** Null where shortcuts of only modifiers don't work. */
    @Nullable
    private ModifierShortcuts modifiers() {
        if (modifiers == null && platform.isResolvable()) {
            var keys = platform.get().modifierKeys();
            modifiers = keys == null ? null : new ModifierShortcuts(keys, this);
        }
        return modifiers;
    }

    /** The desktop shows and keeps it, so it holds nothing that can be a password. */
    static String name(GlobalShortcut shortcut) {
        return StreamEx.of(shortcut.pressed(), shortcut.released()).map(commands -> ActionTitle.of(commands, "", PCPanelControlEvent.SHORTCUT))
                       .findFirst(StringUtils::isNotBlank).orElse("PCPanel shortcut");
    }

    @Override
    public synchronized void pressed(String id) {
        var combo = wanted.get(id);
        if (combo == null || recording || held.containsKey(id)) {
            return;
        }
        var shortcut = StreamEx.of(save.get().getShortcuts()).findFirst(candidate -> id.equals(candidate.id())).orElse(null);
        if (shortcut == null) {
            return;
        }
        var serial = serialFor(shortcut);
        var captured = StreamEx.of(captures.stream()).anyMatch(capture -> capture.capturePress(serial, PCPanelControlEvent.SHORTCUT));
        held.put(id, new Held(serial, combo.combo(), shortcut.released(), captured));
        presses.fire(new ShortcutPressEvent(serial, true));
        if (!captured) {
            run(serial, shortcut.pressed(), Source.PRESS);
        }
    }

    @Override
    public synchronized void released(String id) {
        release(id);
    }

    private CompletableFuture<Void> release(String id) {
        var press = held.remove(id);
        if (press == null) {
            return CompletableFuture.completedFuture(null);
        }
        presses.fire(new ShortcutPressEvent(press.serial(), false));
        if (press.captured()) {
            captures.forEach(capture -> capture.captureRelease(press.serial(), PCPanelControlEvent.SHORTCUT));
            return CompletableFuture.completedFuture(null);
        }
        return run(press.serial(), press.released(), Source.RELEASE);
    }

    private synchronized CompletableFuture<Void> releaseAll() {
        return CompletableFuture.allOf(StreamEx.of(new ArrayList<>(held.keySet())).map(this::release).toArray(CompletableFuture[]::new));
    }

    private CompletableFuture<Void> run(String serial, @Nullable Commands commands, Source source) {
        return Commands.hasCommands(commands)
                ? dispatcher.run(new PCPanelControlEvent(serial, PCPanelControlEvent.SHORTCUT, commands, false, null, source))
                : CompletableFuture.completedFuture(null);
    }

    /** The chosen device, else the one used last, else any that is connected; blank without a device. */
    private String serialFor(GlobalShortcut shortcut) {
        if (StringUtils.isNotBlank(shortcut.device())) {
            return shortcut.device();
        }
        var last = lastUsed;
        return devices.getDevice(last).isPresent() ? last : StreamEx.of(devices.all()).map(Device::getSerialNumber).findFirst().orElse("");
    }

    public synchronized void recording(boolean on) {
        recording = on;
        debouncer.cancel(recordingKey);
        if (on) {
            List.copyOf(held.keySet()).forEach(this::released);
            debouncer.debounce(recordingKey, () -> recording(false), RECORDING_MAX_S, TimeUnit.SECONDS);
        }
        if (platform.isResolvable()) {
            platform.get().pause(on);
        }
        if (modifiers != null) {
            modifiers.pause(on);
        }
    }

    public void ask() {
        if (platform.isResolvable()) {
            platform.get().ask();
        }
    }

    public synchronized ShortcutsDto states() {
        if (!platform.isResolvable()) {
            return new ShortcutsDto(null, "Shortcuts don't work on this system", List.of());
        }
        var keys = platform.get();
        var states = new ArrayList<ShortcutStateDto>();
        refused.forEach((id, status) -> states.add(new ShortcutStateDto(id, status, null)));
        wanted.forEach((id, want) -> {
            var state = want.combo().onlyModifiers() ? ShortcutKeys.State.ACTIVE : keys.state(id);
            states.add(new ShortcutStateDto(id, state.status(), state.keys()));
        });
        return new ShortcutsDto(keys.desktop(), keys.unavailable(), states);
    }
}
