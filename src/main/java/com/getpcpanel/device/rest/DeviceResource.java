package com.getpcpanel.device.rest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import org.apache.commons.lang3.Strings;

import com.getpcpanel.alerts.ConditionMigration;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.feedback.FeedbackService;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.integration.device.BrightnessService;
import com.getpcpanel.profile.BankService;
import com.getpcpanel.profile.BankSwitcher;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.BankChangedEvent;
import com.getpcpanel.profile.LightingChangedToDefaultEvent;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileBanks;
import com.getpcpanel.profile.ProfileSwitchedEvent;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.rest.EventBroadcaster;
import com.getpcpanel.rest.EventBroadcaster.AssignmentChangedEvent.Kinds;
import com.getpcpanel.rest.EventBroadcaster.AssignmentChangedEvent;
import com.getpcpanel.rest.EventBroadcaster.BanksChangedEvent;
import com.getpcpanel.rest.EventBroadcaster.DeviceRenamedEvent;
import com.getpcpanel.rest.EventBroadcaster.KnobSettingChangedEvent;
import com.getpcpanel.rest.EventBroadcaster.LightingChangedEvent;
import com.getpcpanel.rest.EventBroadcaster.OutputChangedEvent;
import com.getpcpanel.rest.EventBroadcaster.VisualColorsChangedEvent;
import com.getpcpanel.rest.model.dto.ControlAssignmentsUpdateDto;
import com.getpcpanel.rest.model.dto.DeviceDto;
import com.getpcpanel.rest.model.dto.ProfileDto;
import com.getpcpanel.rest.model.dto.ProfileSettingsDto;
import com.getpcpanel.rest.model.dto.OutputDefaultDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import one.util.streamex.EntryStream;
import one.util.streamex.StreamEx;

@Path("/api/devices")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class DeviceResource {
    @Inject BankService bankService;
    @Inject BankSwitcher bankSwitcher;
    @Inject EventBroadcaster broadcaster;
    @Inject DeviceHolder deviceHolder;
    @Inject SaveService saveService;
    @Inject FeedbackService feedback;
    @Inject BrightnessService brightnessService;
    @Inject Event<Object> eventBus;

    @GET
    public List<DeviceDto> listDevices() {
        var save = saveService.get();
        var live = StreamEx.of(deviceHolder.all())
                           .map(d -> DeviceDto.from(d, save.getDeviceSave(d.getSerialNumber())))
                           .toList();
        var liveSerials = StreamEx.of(live).map(DeviceDto::serial).toSet();
        // Union of live devices (connected=true) and persisted-but-offline devices (connected=false).
        var offline = EntryStream.of(save.getDevices())
                                 .filterKeys(serial -> !liveSerials.contains(serial))
                                 .mapKeyValue((serial, ds) -> DeviceDto.from(serial, ds, ds.getCapabilities()))
                                 .toList();
        return StreamEx.of(live).append(offline).toList();
    }

    @GET
    @Path("/{serial}")
    public DeviceDto getDevice(@PathParam("serial") String serial) {
        return deviceHolder.getDevice(serial)
                           .map(device -> DeviceDto.from(device, saveService.get().getDeviceSave(serial)))
                           .orElseGet(() -> {
                               var deviceSave = getDeviceSave(serial);
                               return DeviceDto.from(serial, deviceSave, deviceSave.getCapabilities());
                           });
    }

    @PUT
    @Path("/{serial}/name")
    @Consumes(MediaType.TEXT_PLAIN)
    public Response renameDevice(@PathParam("serial") String serial, String name) {
        var live = deviceHolder.getDevice(serial);
        if (live.isPresent()) {
            live.get().setDisplayName(name);
        } else {
            getDeviceSave(serial).setDisplayName(name); // a saved device that isn't connected
        }
        saveService.save();
        eventBus.fire(new DeviceRenamedEvent(serial, name));
        return Response.ok().build();
    }

    /** Lists the devices in this order; those it leaves out, or that are new later, come after them. */
    @PUT
    @Path("/order")
    public Response reorderDevices(List<String> order) {
        var save = saveService.get();
        save.setDeviceOrder(StreamEx.of(order).filter(save.getDevices()::containsKey).distinct().toList());
        saveService.save();
        return Response.ok().build();
    }

    /** Forgets a saved device that isn't connected; 409 while it is (it would be added back). */
    @DELETE
    @Path("/{serial}")
    public Response removeDevice(@PathParam("serial") String serial) {
        if (deviceHolder.getDevice(serial).isPresent()) {
            return Response.status(Response.Status.CONFLICT).build();
        }
        if (saveService.get().getDevices().remove(serial) == null) {
            throw new NotFoundException("Device not found: " + serial);
        }
        saveService.save();
        return Response.noContent().build();
    }

    // ── Profiles ──────────────────────────────────────────────────────────────

    @GET
    @Path("/{serial}/profiles")
    public List<ProfileDto> listProfiles(@PathParam("serial") String serial) {
        var deviceSave = getDeviceSave(serial);
        return StreamEx.of(deviceSave.getProfiles()).map(ProfileDto::from).toList();
    }

    @POST
    @Path("/{serial}/profiles")
    @Consumes(MediaType.TEXT_PLAIN)
    public Response createProfile(@PathParam("serial") String serial, String name) {
        var deviceSave = getDeviceSave(serial);
        var profile = new Profile(name, defaultLightingFor(deviceSave));
        deviceSave.getProfiles().add(profile);
        saveService.save();
        return Response.ok(ProfileDto.from(profile)).build();
    }

    @DELETE
    @Path("/{serial}/profiles/{name}")
    public Response deleteProfile(@PathParam("serial") String serial, @PathParam("name") String name) {
        var deviceSave = getDeviceSave(serial);
        deviceSave.getProfiles().removeIf(p -> p.getName().equals(name));
        saveService.save();
        return Response.noContent().build();
    }

    @PUT
    @Path("/{serial}/profiles/{name}/rename")
    @Consumes(MediaType.TEXT_PLAIN)
    public Response renameProfile(@PathParam("serial") String serial, @PathParam("name") String name, String newName) {
        var trimmed = newName == null ? "" : newName.trim();
        if (trimmed.isEmpty()) {
            return Response.status(Response.Status.BAD_REQUEST).build();
        }
        var deviceSave = getDeviceSave(serial);
        var profile = deviceSave.getProfile(name).orElseThrow(() -> new NotFoundException("Profile not found: " + name));
        if (name.equals(trimmed)) {
            return Response.ok().build();
        }
        if (deviceSave.getProfile(trimmed).isPresent()) {
            return Response.status(Response.Status.CONFLICT).build();
        }
        profile.setName(trimmed);
        // Keep the current-profile pointer valid when the active profile is the one renamed.
        if (name.equals(deviceSave.getCurrentProfileName())) {
            deviceSave.setCurrentProfileName(trimmed);
        }
        saveService.save();
        return Response.ok().build();
    }

    @PUT
    @Path("/{serial}/profiles/current")
    @Consumes(MediaType.TEXT_PLAIN)
    public Response switchProfile(@PathParam("serial") String serial, String name) {
        var deviceSave = getDeviceSave(serial);
        deviceSave.getProfile(name).orElseThrow(() -> new NotFoundException("Profile not found: " + name));
        deviceHolder.getDevice(serial).ifPresentOrElse(
                device -> device.switchProfile(name),
                () -> {
                    deviceSave.setCurrentProfile(name);
                    saveService.save();
                    eventBus.fire(new ProfileSwitchedEvent(serial, name));
                });
        return Response.ok().build();
    }

    @PUT
    @Path("/{serial}/profiles/order")
    public Response reorderProfiles(@PathParam("serial") String serial, List<String> order) {
        var deviceSave = getDeviceSave(serial);
        var current = deviceSave.getProfiles();
        var byName = StreamEx.of(current).toMap(Profile::getName, p -> p, (a, b) -> a);
        var reordered = new ArrayList<Profile>(current.size());
        for (var name : order) {
            var p = byName.get(name);
            if (p != null && !reordered.contains(p)) {
                reordered.add(p);
            }
        }
        // Keep any profiles the client didn't mention (in their original order) so none are ever dropped.
        for (var p : current) {
            if (!reordered.contains(p)) {
                reordered.add(p);
            }
        }
        current.clear();
        current.addAll(reordered);
        saveService.save();
        return Response.ok().build();
    }

    @GET
    @Path("/{serial}/profiles/{name}/settings")
    public ProfileSettingsDto getProfileSettings(@PathParam("serial") String serial, @PathParam("name") String name) {
        return ProfileSettingsDto.from(getProfile(serial, name));
    }

    @PUT
    @Path("/{serial}/profiles/{name}/settings")
    public Response setProfileSettings(@PathParam("serial") String serial, @PathParam("name") String name, ProfileSettingsDto dto) {
        var deviceSave = getDeviceSave(serial);
        var profile = deviceSave.getProfile(name).orElseThrow(() -> new NotFoundException("Profile not found: " + name));
        profile.setFocusBackOnLost(dto.focusBackOnLost());
        profile.setActivateApplications(dto.activateApplications() == null ? new ArrayList<>() : new ArrayList<>(dto.activateApplications()));
        // Exactly one profile may be the main profile.
        if (dto.isMainProfile()) {
            StreamEx.of(deviceSave.getProfiles()).forEach(p -> p.setMainProfile(p == profile));
        } else {
            profile.setMainProfile(false);
        }
        // Exactly one profile may be the base layer (the fallback for unconfigured/unlit controls).
        var baseLayerChanged = profile.isBaseLayer() != dto.isBaseLayer();
        if (dto.isBaseLayer()) {
            StreamEx.of(deviceSave.getProfiles()).forEach(p -> p.setBaseLayer(p == profile));
        } else {
            profile.setBaseLayer(false);
        }
        saveService.save();
        // Changing the base layer alters how the active profile renders AND which fallbacks the UI shows.
        // Re-apply lighting and re-broadcast the active profile (the snapshot now carries the new
        // base-layer snapshot); the profile-switched observers also recompute mute / band colors.
        if (baseLayerChanged) {
            deviceHolder.getDevice(serial).ifPresent(device -> device.setLighting(device.getSavedLightingConfig(), true));
            eventBus.fire(new ProfileSwitchedEvent(serial, deviceSave.getCurrentProfileName()));
            eventBus.fire(new VisualColorsChangedEvent(serial));
        }
        return Response.ok().build();
    }

    // ── Button/Dial assignments ────────────────────────────────────────────────

    @GET
    @Path("/{serial}/profiles/{profile}/buttons/{index}")
    public Commands getButton(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index) {
        return getProfile(serial, profileName).getButtonData(index);
    }

    @PUT
    @Path("/{serial}/profiles/{profile}/buttons/{index}")
    public Response setButton(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index,
            Commands commands) {
        getProfile(serial, profileName).setButtonData(index, commands);
        saveService.save();
        eventBus.fire(new AssignmentChangedEvent(serial, profileName, Kinds.button, index, commands));
        return Response.ok().build();
    }

    @GET
    @Path("/{serial}/profiles/{profile}/dblbuttons/{index}")
    public Commands getDblButton(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index) {
        return Optional.ofNullable(getProfile(serial, profileName).getDblButtonData(index))
                       .orElse(Commands.EMPTY);
    }

    @PUT
    @Path("/{serial}/profiles/{profile}/dblbuttons/{index}")
    public Response setDblButton(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index,
            Commands commands) {
        getProfile(serial, profileName).setDblButtonData(index, commands);
        saveService.save();
        eventBus.fire(new AssignmentChangedEvent(serial, profileName, Kinds.dblbutton, index, commands));
        return Response.ok().build();
    }

    @GET
    @Path("/{serial}/profiles/{profile}/dials/{index}")
    public Commands getDial(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index) {
        return Optional.ofNullable(getProfile(serial, profileName).getDialData(index))
                       .orElse(Commands.EMPTY);
    }

    @PUT
    @Path("/{serial}/profiles/{profile}/dials/{index}")
    public Response setDial(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index,
            Commands commands) {
        getProfile(serial, profileName).setDialData(index, commands);
        saveService.save();
        eventBus.fire(new AssignmentChangedEvent(serial, profileName, Kinds.dial, index, commands));
        return Response.ok().build();
    }

    /**
     * What a control's outputs show in the profile; an empty setting shows the defaults. A {@code condition} that is a
     * template becomes the light's list of conditions, in place of those it had.
     */
    @PUT
    @Path("/{serial}/profiles/{profile}/outputs/{index}")
    public Response setOutput(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index,
            OutputSetting setting) {
        var profile = getProfile(serial, profileName);
        var data = profile.getOutputData();
        var templated = setting != null && Strings.CS.contains(setting.getCondition(), "{{");
        if (templated) {
            data.put(index, setting);
            ConditionMigration.setLight(profile, index, setting.getCondition());
        }
        if (setting == null || setting.isEmpty()) {
            data.remove(index);
        } else {
            data.put(index, setting);
        }
        saveService.save();
        eventBus.fire(new OutputChangedEvent(serial, profileName, index, data.get(index)));
        if (templated) {
            broadcaster.resend(serial); // the conditions are no part of the output
        }
        return Response.ok().build();
    }

    /** What decides a control's outputs while their own fields are empty, and what that gives now. */
    @GET
    @Path("/{serial}/profiles/{profile}/outputs/{index}/defaults")
    public List<OutputDefaultDto> outputDefaults(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index) {
        return feedback.defaults(serial, getProfile(serial, profileName), index);
    }

    @GET
    @Path("/{serial}/profiles/{profile}/knobsettings/{index}")
    public KnobSetting getKnobSettings(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index) {
        return getProfile(serial, profileName).getKnobSettings(index);
    }

    @PUT
    @Path("/{serial}/profiles/{profile}/knobsettings/{index}")
    public Response setKnobSettings(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index,
            KnobSetting settings) {
        var knob = getProfile(serial, profileName).getKnobSettings(index);
        knob.copyFrom(settings);
        saveService.save();
        eventBus.fire(new KnobSettingChangedEvent(serial, profileName, index, knob));
        return Response.ok().build();
    }

    // ── Lighting ──────────────────────────────────────────────────────────────

    @GET
    @Path("/{serial}/lighting")
    public LightingConfig getLighting(@PathParam("serial") String serial) {
        var live = deviceHolder.getDevice(serial);
        if (live.isPresent()) {
            return live.get().getSavedLightingConfig();
        }
        // Disconnected: render the current (or first) profile's saved lighting from persistence
        // without creating a profile — a GET must not mutate the saved state.
        var deviceSave = getDeviceSave(serial);
        return deviceSave.getProfile(deviceSave.getCurrentProfileName())
                         .or(() -> deviceSave.getProfiles().stream().findFirst())
                         .map(Profile::lightingConfig)
                         .orElseGet(defaultLightingFor(deviceSave));
    }

    @PUT
    @Path("/{serial}/lighting")
    public Response setLighting(@PathParam("serial") String serial, LightingConfig config) {
        var live = deviceHolder.getDevice(serial);
        if (live.isEmpty()) { // a saved device that isn't connected: its current profile keeps the lighting for when it is
            var deviceSave = getDeviceSave(serial);
            deviceSave.getProfile(deviceSave.getCurrentProfileName()).or(() -> deviceSave.getProfiles().stream().findFirst())
                      .orElseThrow(NotFoundException::new).setLightingConfig(config);
            saveService.save();
            eventBus.fire(new LightingChangedEvent(serial, config));
            return Response.ok().build();
        }
        var device = live.get();
        if (config.getGlobalBrightness() != device.getSavedLightingConfig().getGlobalBrightness()) {
            // Moving the brightness slider takes over from a brightness a button set.
            brightnessService.clearButtonBrightness(serial);
        }
        device.setSavedLighting(config);
        saveService.save();
        eventBus.fire(new LightingChangedToDefaultEvent(serial));
        eventBus.fire(new LightingChangedEvent(serial, config));
        return Response.ok().build();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Default-lighting supplier for a device built from its persisted capability snapshot, so
     * profile/lighting operations work without a live device. Falls back to a solid-color default
     * when capabilities were never back-filled (e.g. a legacy save for a device never reconnected).
     */
    public static Supplier<LightingConfig> defaultLightingFor(DeviceSave deviceSave) {
        var caps = deviceSave.getCapabilities();
        return caps == null
                ? () -> LightingConfig.createAllColor("#0065FF")
                : () -> LightingConfig.defaultLightingConfig(caps);
    }

    private DeviceSave getDeviceSave(String serial) {
        var save = saveService.get();
        var deviceSave = save.getDevices().get(serial);
        if (deviceSave == null) {
            throw new NotFoundException("Device not found: " + serial);
        }
        return deviceSave;
    }

    private Profile getProfile(String serial, String profileName) {
        return getDeviceSave(serial).getProfile(profileName)
                                    .orElseThrow(() -> new NotFoundException("Profile not found: " + profileName));
    }

    @PUT
    @Path("/{serial}/profiles/{profile}/controls/{index}")
    public Response setControlAssignments(@PathParam("serial") String serial,
            @PathParam("profile") String profileName,
            @PathParam("index") int index,
            ControlAssignmentsUpdateDto update) {
        var profile = getProfile(serial, profileName);
        var changed = false;

        if (update.analog() != null) {
            profile.setDialData(index, update.analog());
            eventBus.fire(new AssignmentChangedEvent(serial, profileName, Kinds.dial, index, update.analog()));
            changed = true;
        }

        if (update.button() != null) {
            profile.setButtonData(index, update.button());
            eventBus.fire(new AssignmentChangedEvent(serial, profileName, Kinds.button, index, update.button()));
            changed = true;
        }

        if (update.dblButton() != null) {
            profile.setDblButtonData(index, update.dblButton());
            eventBus.fire(new AssignmentChangedEvent(serial, profileName, Kinds.dblbutton, index, update.dblButton()));
            changed = true;
        }

        if (update.releaseButton() != null) {
            profile.setReleaseButtonData(index, update.releaseButton());
            eventBus.fire(new AssignmentChangedEvent(serial, profileName, Kinds.releasebutton, index, update.releaseButton()));
            changed = true;
        }

        if (update.holdButton() != null) {
            profile.setHoldButtonData(index, update.holdButton());
            eventBus.fire(new AssignmentChangedEvent(serial, profileName, Kinds.holdbutton, index, update.holdButton()));
            changed = true;
        }

        if (update.banks() != null) {
            if (ProfileBanks.hasBanks(update.banks())) {
                profile.getBanks().put(index, update.banks());
            } else {
                profile.getBanks().remove(index);
            }
            banksChanged(serial, profile, ProfileBanks.normalize(profile));
            changed = true;
        }

        if (update.knobSetting() != null) {
            var knob = profile.getKnobSettings(index);
            knob.copyFrom(update.knobSetting());
            eventBus.fire(new KnobSettingChangedEvent(serial, profileName, index, knob));
            changed = true;
        }

        if (changed) {
            saveService.save();
        }

        return Response.ok().build();
    }

    /** The body of a bank switch: the bank's name. */
    public record ActiveBankDto(String name) {
    }

    /** Makes a bank of the profile in use the active one; 409 when that profile has no such bank or the device isn't connected. */
    @PUT
    @Path("/{serial}/active-bank")
    public Response activateBank(@PathParam("serial") String serial, ActiveBankDto bank) {
        return Response.status(bankSwitcher.selectNamed(serial, bank.name()) ? Response.Status.OK : Response.Status.CONFLICT).build();
    }

    /** The body of a bank rename: the bank's name and the name it gets. */
    public record BankRenameDto(String from, String to) {
    }

    /**
     * Renames a bank on every control of the profile, and in its Select bank actions; 409 when the name is taken. A bank
     * of the base layer is renamed for the profiles that use it from there too.
     */
    @PUT
    @Path("/{serial}/profiles/{profile}/banks/rename")
    public Response renameBank(@PathParam("serial") String serial, @PathParam("profile") String profileName, BankRenameDto rename) {
        var profile = getProfile(serial, profileName);
        if (!ProfileBanks.rename(profile, rename.from(), rename.to())) {
            return Response.status(Response.Status.CONFLICT).build();
        }
        var to = rename.to().strip();
        bankService.renamed(serial, profileName, rename.from(), to);
        if (profile.isBaseLayer()) {
            renameInherited(serial, profile, rename.from(), to);
        }
        banksChanged(serial, profile, Set.of());
        eventBus.fire(new BankChangedEvent(serial, profileName, to));
        saveService.save();
        return Response.ok().build();
    }

    /**
     * Follows a rename of a base layer bank in the device's other profiles: their Select bank actions and the bank they
     * run. A profile with a bank of its own by the old name means that one, and keeps it.
     */
    private void renameInherited(String serial, Profile baseLayer, String from, String to) {
        for (var other : saveService.get().getDeviceSave(serial).getProfiles()) {
            if (other == baseLayer || ProfileBanks.order(other).stream().anyMatch(from::equalsIgnoreCase)) {
                continue;
            }
            ProfileBanks.renameInActions(other, bank -> bank.equalsIgnoreCase(from) ? to : bank);
            bankService.renamed(serial, other.getName(), from, to);
        }
    }

    /** Puts the profile's banks in this order: next and previous bank go through it, and every control's chips follow it. */
    @PUT
    @Path("/{serial}/profiles/{profile}/banks/order")
    public Response orderBanks(@PathParam("serial") String serial, @PathParam("profile") String profileName, List<String> order) {
        var profile = getProfile(serial, profileName);
        banksChanged(serial, profile, ProfileBanks.reorder(profile, order == null ? List.of() : order));
        saveService.save();
        return Response.ok().build();
    }

    /**
     * Tells what follows a profile's banks: the controls whose own actions became another bank's ({@code swapped}) send
     * their actions, every control its banks, and the page a new snapshot with the bank order.
     */
    private void banksChanged(String serial, Profile profile, Set<Integer> swapped) {
        var name = profile.getName();
        for (var control : swapped) {
            eventBus.fire(new AssignmentChangedEvent(serial, name, Kinds.dial, control, orEmpty(profile.getDialData().get(control))));
            eventBus.fire(new AssignmentChangedEvent(serial, name, Kinds.button, control, orEmpty(profile.getButtonData().get(control))));
            eventBus.fire(new AssignmentChangedEvent(serial, name, Kinds.dblbutton, control, orEmpty(profile.getDblButtonData().get(control))));
            eventBus.fire(new AssignmentChangedEvent(serial, name, Kinds.releasebutton, control, orEmpty(profile.getReleaseButtonData().get(control))));
            eventBus.fire(new AssignmentChangedEvent(serial, name, Kinds.holdbutton, control, orEmpty(profile.getHoldButtonData().get(control))));
        }
        profile.getBanks().forEach((control, banks) -> eventBus.fire(new BanksChangedEvent(serial, name, control, banks)));
        broadcaster.resend(serial);
    }

    private static Commands orEmpty(@Nullable Commands commands) {
        return commands == null ? Commands.EMPTY : commands;
    }
}
