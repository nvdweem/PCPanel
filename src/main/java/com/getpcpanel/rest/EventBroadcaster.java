package com.getpcpanel.rest;

import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.getpcpanel.rest.model.ws.WsBankChangedEvent;
import com.getpcpanel.rest.model.ws.WsOutputFollowingEvent;
import com.getpcpanel.rest.model.ws.WsOutputLevelsEvent;
import com.getpcpanel.device.feedback.FollowingOutputsChangedEvent;
import com.getpcpanel.device.feedback.OutputLevelsChangedEvent;
import com.getpcpanel.device.provider.pcpanel.ProVisualColorsService;
import com.getpcpanel.integration.device.BrightnessService;
import com.getpcpanel.integration.device.BrightnessService.BrightnessOwnerChangedEvent;
import com.getpcpanel.agent.AgentChangedSettingsEvent;
import com.getpcpanel.agent.AgentRequestsChangedEvent;
import com.getpcpanel.alerts.AlertsLitEvent;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.ButtonPressEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceCommunicationHandler.KnobRotateEvent;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.DeviceHolder.DeviceFullyConnectedEvent;
import com.getpcpanel.device.provider.pcpanel.DeviceScanner.DeviceDisconnectedEvent;
import com.getpcpanel.profile.BankChangedEvent;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.HistoryChangedEvent;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileSwitchedEvent;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.device.provider.pcpanel.ProVisualColorsService.ProVisualColors;
import com.getpcpanel.device.Device;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.rest.model.dto.DeviceSnapshotDto;
import com.getpcpanel.rest.model.dto.ProfileSnapshotDto;
import com.getpcpanel.integration.IntegrationStatusChangedEvent;
import com.getpcpanel.rest.model.ws.WsAgentRequestsEvent;
import com.getpcpanel.rest.model.ws.WsSettingsChangedEvent;
import com.getpcpanel.rest.model.ws.WsAlertsLitEvent;
import com.getpcpanel.rest.model.ws.WsIntegrationStatusEvent;
import com.getpcpanel.rest.model.ws.WsAssignmentChangedEvent;
import com.getpcpanel.rest.model.ws.WsBrightnessOwnerEvent;
import com.getpcpanel.rest.model.ws.WsButtonEvent;
import com.getpcpanel.rest.model.ws.WsBanksChangedEvent;
import com.getpcpanel.rest.model.ws.WsControlSettingChangedEvent;
import com.getpcpanel.rest.model.ws.WsDeviceOrderEvent;
import com.getpcpanel.rest.model.ws.WsDeviceRemovedEvent;
import com.getpcpanel.rest.model.ws.WsOutputChangedEvent;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.rest.model.ws.WsDeviceConnectedEvent;
import com.getpcpanel.rest.model.ws.WsDeviceDisconnectedEvent;
import com.getpcpanel.rest.model.ws.WsDeviceRenamedEvent;
import com.getpcpanel.device.feedback.ControlPositionEvent;
import com.getpcpanel.device.provider.midi.virtual.VirtualFunctionEvent;
import com.getpcpanel.device.provider.midi.virtual.VirtualFunctions;
import com.getpcpanel.rest.model.ws.WsControlPositionEvent;
import com.getpcpanel.rest.model.ws.WsVirtualFunctionEvent;
import com.getpcpanel.rest.model.ws.WsKnobEvent;
import com.getpcpanel.rest.model.ws.WsLightingChangedEvent;
import com.getpcpanel.rest.model.ws.WsNewVersionAvailableEvent;
import com.getpcpanel.rest.model.ws.WsProfileSwitchedEvent;
import com.getpcpanel.rest.model.ws.WsHistoryChangedEvent;
import com.getpcpanel.rest.model.ws.WsVisualColorsChangedEvent;
import com.getpcpanel.util.app.AppShutdownState;
import com.getpcpanel.util.version.VersionChecker.NewVersionAvailableEvent;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Log4j2
@ApplicationScoped
public class EventBroadcaster {
    @Inject ObjectMapper objectMapper;
    @Inject SaveService saveService;
    @Inject DeviceHolder deviceHolder;
    @Inject ProVisualColorsService proVisualColorsService;
    @Inject WebSocketBroadcastQueue broadcastQueue;
    @Inject BrightnessService brightnessService;
    @Inject BaseLayerService baseLayer;
    @Inject VirtualFunctions virtualFunctions;

    // The version check runs once at startup and may complete before any browser opens the
    // websocket. Cache the result so EventWebSocket can replay it to clients that connect later.
    private volatile WsNewVersionAvailableEvent latestNewVersion;
    /** Same for the notification lights showing now: a client that connects later still sees them. */
    private volatile WsAlertsLitEvent latestAlertsLit = new WsAlertsLitEvent(List.of(), List.of());
    /** Same for which integrations are connected. */
    private volatile WsIntegrationStatusEvent latestIntegrationStatus = new WsIntegrationStatusEvent(Map.of());
    /** Saved devices the UI has been told are offline, and the save they were read from. */
    private final Set<String> offlineShown = ConcurrentHashMap.newKeySet();
    /** What each device's outputs show, by serial. */
    private final Map<String, OutputLevelsChangedEvent> outputLevels = new ConcurrentHashMap<>();
    /** Which lights of each device follow something, by serial. */
    private final Map<String, Set<Integer>> following = new ConcurrentHashMap<>();
    @Nullable private volatile Save offlineSave;
    /** The order of the devices as the UI was last told. */
    private volatile List<String> shownOrder = List.of();

    private boolean shouldSkipBroadcast() {
        return AppShutdownState.isShuttingDown();
    }

    /**
     * Queues an event for the browser. Serializing here, on the thread that produced the event, keeps
     * the frame a snapshot of the state at that moment; the sending itself is the dispatcher's job, so
     * that no producer ever waits on a websocket client — see {@link WebSocketBroadcastQueue}.
     */
    private void broadcast(Object event) {
        if (shouldSkipBroadcast())
            return;
        try {
            broadcastQueue.enqueue(objectMapper.writeValueAsString(event));
        } catch (JacksonException e) {
            log.warn("Failed to serialize event", e);
        }
    }

    // ── Existing operational events ────────────────────────────────────────────

    public void onDeviceConnected(@Observes DeviceFullyConnectedEvent event) {
        var serial = event.device().getSerialNumber();
        var save = saveService.get().getDeviceSave(serial);
        if (save == null) {
            log.debug("Skipping device_connected broadcast for {} because no device save exists", serial);
            return;
        }

        offlineShown.remove(serial);
        broadcast(new WsDeviceConnectedEvent(snapshot(event.device(), save)));
    }

    /** The device's full state for the UI, as sent when it connects and to every client that connects later. */
    public DeviceSnapshotDto snapshot(Device device, DeviceSave save) {
        var shown = outputLevels.getOrDefault(device.getSerialNumber(), new OutputLevelsChangedEvent(device.getSerialNumber(), Map.of()));
        return DeviceSnapshotDto.from(device, save, proVisualColorsService, brightnessService.owner(device.getSerialNumber()).orElse(null),
                baseLayer.activeBankName(device.getSerialNumber(), device.currentProfile()),
                shown, following.getOrDefault(device.getSerialNumber(), Set.of()), virtualFunctions.of(device.getSerialNumber()));
    }

    /** Kept for the snapshot a client gets when it connects later. */
    void onOutputLevels(@Observes OutputLevelsChangedEvent event) {
        outputLevels.put(event.serial(), event);
        broadcast(new WsOutputLevelsEvent(event.serial(), event.levels(), event.lights(), event.texts(), event.faces()));
    }

    void onFollowingOutputs(@Observes FollowingOutputsChangedEvent event) {
        following.put(event.serial(), event.outputs());
        broadcast(new WsOutputFollowingEvent(event.serial(), event.outputs()));
    }

    public void onDeviceDisconnected(@Observes DeviceDisconnectedEvent event) {
        outputLevels.remove(event.serialNum());
        broadcast(new WsDeviceDisconnectedEvent(event.serialNum()));
        showOffline(event.serialNum()); // it stays listed, drawn from its save
    }

    /**
     * Keeps the UI's list of saved, unconnected devices in step with the save: one that appears (an undo, a restore) is
     * shown, one that is gone (removed) is dropped, and all are shown again from a replaced save.
     */
    void onSave(@Observes SaveService.SaveEvent event) {
        var save = event.save();
        var replaced = save != offlineSave;
        offlineSave = save;
        if (!save.getDeviceOrder().equals(shownOrder)) {
            broadcast(deviceOrder());
        }
        for (var serial : List.copyOf(offlineShown)) {
            if (save.getDeviceSave(serial) == null) {
                offlineShown.remove(serial);
                broadcast(new WsDeviceRemovedEvent(serial));
            }
        }
        for (var serial : List.copyOf(save.getDevices().keySet())) {
            if (deviceHolder.getDevice(serial).isEmpty() && (replaced || !offlineShown.contains(serial))) {
                showOffline(serial);
            }
        }
    }

    /** The order of the devices, for a client that just connected and for all when it changed. */
    WsDeviceOrderEvent deviceOrder() {
        var order = List.copyOf(saveService.get().getDeviceOrder());
        shownOrder = order;
        return new WsDeviceOrderEvent(order);
    }

    /** The snapshots of every saved device that isn't connected, for a client that just connected. */
    List<DeviceSnapshotDto> offlineSnapshots() {
        var save = saveService.get();
        if (save == null) {
            return List.of();
        }
        return StreamEx.ofKeys(save.getDevices())
                       .filter(serial -> deviceHolder.getDevice(serial).isEmpty())
                       .map(serial -> DeviceSnapshotDto.offline(serial, save.getDeviceSave(serial)))
                       .nonNull()
                       .peek(s -> offlineShown.add(s.serial()))
                       .toList();
    }

    /** Sends device {@code serial}'s state again, after a change that has no event of its own (its notifications). */
    public void resend(String serial) {
        var deviceSave = saveService.get().getDeviceSave(serial);
        if (deviceSave == null) {
            return;
        }
        deviceHolder.getDevice(serial).ifPresentOrElse(device -> broadcast(snapshot(device, deviceSave)), () -> showOffline(serial));
    }

    private void showOffline(String serial) {
        var save = saveService.get();
        var deviceSave = save == null ? null : save.getDeviceSave(serial);
        var snapshot = deviceSave == null ? null : DeviceSnapshotDto.offline(serial, deviceSave);
        if (snapshot != null) {
            offlineShown.add(serial);
            broadcast(snapshot);
        }
    }

    public void onKnobRotate(@Observes KnobRotateEvent event) {
        broadcast(new WsKnobEvent(event.serialNum(), event.knob(), event.value(), event.ticks()));
    }

    void onVirtualFunction(@Observes VirtualFunctionEvent event) {
        broadcast(new WsVirtualFunctionEvent(event.serial(), event.function()));
    }

    void onControlPosition(@Observes ControlPositionEvent event) {
        broadcast(new WsControlPositionEvent(event.serial(), event.index(), event.value()));
    }

    public void onButtonPress(@Observes ButtonPressEvent event) {
        broadcast(new WsButtonEvent(event.serialNum(), event.button(), event.pressed()));
    }

    // ── Mutation patch events ──────────────────────────────────────────────────

    public void onDeviceRenamed(@Observes DeviceRenamedEvent event) {
        broadcast(new WsDeviceRenamedEvent(event.serial(), event.displayName()));
    }

    public void onProfileSwitched(@Observes ProfileSwitchedEvent event) {
        var deviceSave = saveService.get().getDeviceSave(event.serial());
        if (deviceSave == null) {
            return;
        }
        deviceSave.getProfile(event.profileName()).ifPresent(profile -> {
            var colors = colorsFor(event.serial());
            var base = deviceSave.getProfiles().stream().filter(Profile::isBaseLayer).filter(b -> b != profile).findFirst().orElse(null);
            broadcast(new WsProfileSwitchedEvent(event.serial(), event.profileName(), ProfileSnapshotDto.from(profile),
                    base == null ? null : ProfileSnapshotDto.from(base), baseLayer.activeBankName(event.serial(), profile),
                    profile.lightingConfig(), colors.dialColors(), colors.sliderLabelColors(), colors.sliderColors(), colors.logoColor()));
        });
    }

    public void onLightingChanged(@Observes LightingChangedEvent event) {
        var colors = colorsFor(event.serial());
        broadcast(new WsLightingChangedEvent(event.serial(), event.lightingConfig(), colors.dialColors(), colors.sliderLabelColors(), colors.sliderColors(), colors.logoColor()));
    }

    public void onVisualColorsChanged(@Observes VisualColorsChangedEvent event) {
        var colors = colorsFor(event.serial());
        broadcast(new WsVisualColorsChangedEvent(event.serial(), colors.dialColors(), colors.sliderLabelColors(), colors.sliderColors(), colors.logoColor()));
    }

    public void onBrightnessOwnerChanged(@Observes BrightnessOwnerChangedEvent event) {
        broadcast(new WsBrightnessOwnerEvent(event.serial(), event.owner()));
    }

    public void onAssignmentChanged(@Observes AssignmentChangedEvent event) {
        broadcast(new WsAssignmentChangedEvent(event.serial(), event.profile(), event.kind(), event.index(), event.commands()));
    }

    public void onBanksChanged(@Observes BanksChangedEvent event) {
        broadcast(new WsBanksChangedEvent(event.serial(), event.profile(), event.index(), event.banks()));
    }

    /** Another profile's bank can change too (a rename), so the current profile's own is sent. */
    void onBankChanged(@Observes BankChangedEvent event) {
        deviceHolder.getDevice(event.serial()).map(Device::currentProfile)
                    .ifPresent(profile -> broadcast(new WsBankChangedEvent(event.serial(), baseLayer.activeBankName(event.serial(), profile))));
    }

    public void onOutputChanged(@Observes OutputChangedEvent event) {
        broadcast(new WsOutputChangedEvent(event.serial(), event.profile(), event.index(), event.output()));
    }

    public void onSettingChanged(@Observes KnobSettingChangedEvent event) {
        broadcast(new WsControlSettingChangedEvent(event.serial(), event.profile(), event.index(), event.settings()));
    }

    public void onHistoryChanged(@Observes HistoryChangedEvent event) {
        broadcast(new WsHistoryChangedEvent(event.canUndo(), event.canRedo()));
    }

    public void onNewVersionAvailable(@Observes NewVersionAvailableEvent event) {
        var ws = new WsNewVersionAvailableEvent(event.version().versionDisplay(), event.version().html_url());
        latestNewVersion = ws;
        broadcast(ws);
    }

    public void onAlertsLit(@Observes AlertsLitEvent event) {
        var ws = new WsAlertsLitEvent(event.showing(), event.waiting());
        latestAlertsLit = ws;
        broadcast(ws);
    }

    void onIntegrationStatus(@Observes IntegrationStatusChangedEvent event) {
        var ws = new WsIntegrationStatusEvent(event.connected());
        latestIntegrationStatus = ws;
        broadcast(ws);
    }

    void onAgentChangedSettings(@Observes AgentChangedSettingsEvent event) {
        broadcast(new WsSettingsChangedEvent());
    }

    void onAgentRequests(@Observes AgentRequestsChangedEvent event) {
        broadcast(new WsAgentRequestsEvent(event.requests()));
    }

    /** Which integrations are connected; replayed to new WS clients. */
    WsIntegrationStatusEvent latestIntegrationStatus() {
        return latestIntegrationStatus;
    }

    /** The notification lights showing now; replayed to new WS clients. */
    public WsAlertsLitEvent latestAlertsLit() {
        return latestAlertsLit;
    }

    /** Latest new-version notice, or {@code null} if none was detected; replayed to new WS clients. */
    public WsNewVersionAvailableEvent latestNewVersion() {
        return latestNewVersion;
    }

    // ── CDI mutation events (fired by DeviceResource) ─────────────────────────

    public record DeviceRenamedEvent(String serial, String displayName) {
    }

    public record LightingChangedEvent(String serial, LightingConfig lightingConfig) {
    }

    public record VisualColorsChangedEvent(String serial) {
    }

    public record KnobSettingChangedEvent(String serial, String profile, int index, KnobSetting settings) {
    }

    /** A control's banks in {@code profile} changed. */
    public record BanksChangedEvent(String serial, String profile, int index, @Nullable ControlBanks banks) {
    }

    /** What display or light {@code index} shows in {@code profile} changed. */
    public record OutputChangedEvent(String serial, String profile, int index, @Nullable OutputSetting output) {
    }

    public record AssignmentChangedEvent(String serial, String profile, Kinds kind, int index, Commands commands) {
        public enum Kinds {
            dial, button, dblbutton, releasebutton, holdbutton
        }
    }

    private ProVisualColors colorsFor(String serial) {
        return deviceHolder.getDevice(serial)
                           .map(proVisualColorsService::resolve)
                           .orElse(ProVisualColors.empty());
    }
}
