package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.getpcpanel.agent.AgentPlaces.Place;
import com.getpcpanel.commands.curve.CurveService;
import com.getpcpanel.integration.discord.rest.DiscordResource;
import com.getpcpanel.integration.display.rest.DisplayResource;
import com.getpcpanel.integration.homeassistant.rest.HomeAssistantResource;
import com.getpcpanel.integration.obs.rest.ObsResource;
import com.getpcpanel.integration.streamdeck.rest.StreamDeckResource;
import com.getpcpanel.integration.voicemeeter.rest.VoiceMeeterResource;
import com.getpcpanel.integration.volume.EverythingElse;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.wavelink.rest.WaveLinkResource;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileBanks;
import com.getpcpanel.sensors.rest.SensorResource;
import com.getpcpanel.template.rest.TemplateResource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** What a field can be set to on this PC right now: apps, audio devices, OBS scenes and so on, as the UI's pickers list them. */
@ApplicationScoped
public class AgentChoices {
    private static final int DISCORD_SECONDS = 10;
    /** Pictures the UI shows, which are large and say nothing to an agent. */
    private static final List<String> PICTURES = List.of("image", "icon", "avatar", "avatarUrl");

    /** What there is to list; a field's {@code choices} names one. */
    public enum Source {
        apps, audioDevices, outputDevices, inputDevices, profiles, banks, curves, templateVariables, homeAssistantServers, waveLink, streamDeck,
        displays, sensors, obsSources, obsScenes, voicemeeterDials, voicemeeterButtons, discordMembers, discordChannels
    }

    @Inject ObjectMapper mapper;
    @Inject ISndCtrl sndCtrl;
    @Inject CurveService curves;
    @Inject ObsResource obs;
    @Inject WaveLinkResource waveLink;
    @Inject VoiceMeeterResource voicemeeter;
    @Inject DiscordResource discord;
    @Inject HomeAssistantResource homeAssistant;
    @Inject StreamDeckResource streamDeck;
    @Inject DisplayResource displays;
    @Inject SensorResource sensors;
    @Inject TemplateResource templates;

    /** {@code place} is only for what belongs to a device, {@code control}, {@code slot} and {@code path} for template variables. */
    public JsonNode list(Source source, @Nullable Place place, @Nullable String control, @Nullable Slot slot, @Nullable String path) {
        var result = mapper.<JsonNode>valueToTree(switch (source) {
            case apps -> apps();
            case audioDevices -> devices(true, true);
            case outputDevices -> devices(true, false);
            case inputDevices -> devices(false, true);
            case profiles -> on(place).device().getProfiles().stream().map(Profile::getName).toList();
            case banks -> ProfileBanks.order(on(place).profile());
            case curves -> curves.library();
            case templateVariables -> place == null || StringUtils.isBlank(control)
                    ? templates.catalog(path, null, 0, null)
                    : templates.catalog(path, place.serial(), place.control(control), slotName(slot));
            case homeAssistantServers -> homeAssistant.servers();
            case waveLink -> waveLink.listAllDevices();
            case streamDeck -> streamDeck.deck();
            case displays -> displays.list();
            case sensors -> sensors.list();
            case obsSources -> obs.listSources();
            case obsScenes -> obs.listScenes();
            case voicemeeterDials -> voicemeeter.getAdvancedParams();
            case voicemeeterButtons -> voicemeeter.getAdvancedButtonParams();
            case discordMembers -> discord.users();
            case discordChannels -> discord.voiceChannels().toCompletableFuture().completeOnTimeout(List.of(), DISCORD_SECONDS, TimeUnit.SECONDS).join();
        });
        dropPictures(result);
        return result;
    }

    private static Place on(@Nullable Place place) {
        if (place == null) {
            throw new AgentException("Say which device this is for");
        }
        return place;
    }

    private static String slotName(@Nullable Slot slot) {
        return switch (slot == null ? Slot.turn : slot) {
            case turn -> "rotate";
            case press -> "press";
            case doublePress -> "dblpress";
            case hold -> "hold";
            case release -> "release";
        };
    }

    /** The apps running now by executable, with the parts of one that can be set on their own, and the groups of apps. */
    private Object apps() {
        sndCtrl.refreshRunningApplications();
        var names = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        sndCtrl.getRunningApplications().forEach(app -> names.putIfAbsent(app.file().getName(), app.name()));
        var roles = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        roles.putAll(sndCtrl.sessionRoles());
        var result = new ArrayList<Object>();
        names.forEach((executable, title) -> {
            result.add(app(executable, title));
            var parts = new ArrayList<>(AppRef.knownRoles(executable));
            roles.getOrDefault(executable, List.of()).stream().filter(r -> !parts.contains(r)).forEach(parts::add);
            parts.forEach(role -> {
                var ref = executable + AppRef.SEPARATOR + role;
                result.add(app(ref, AppRef.label(ref)));
            });
        });
        for (var group : List.of(EverythingElse.TOKEN, EverythingElse.FOCUS_TOKEN, EverythingElse.ALL_TOKEN)) {
            result.add(app(group, group));
        }
        return result;
    }

    private static Object app(String value, @Nullable String title) {
        var app = new LinkedHashMap<String, String>();
        app.put("value", value);
        app.put("name", StringUtils.defaultIfBlank(title, value));
        return app;
    }

    private Object devices(boolean outputs, boolean inputs) {
        return sndCtrl.devices().stream().filter(d -> outputs && d.isOutput() || inputs && d.isInput()).map(this::device).toList();
    }

    private Object device(AudioDevice device) {
        var result = new LinkedHashMap<String, Object>();
        result.put("id", device.id());
        result.put("name", device.name());
        result.put("plays", device.isOutput());
        result.put("default", device.id().equals(sndCtrl.defaultPlayer()) || device.id().equals(sndCtrl.defaultRecorder()));
        return result;
    }

    private static void dropPictures(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.remove(PICTURES);
        }
        node.forEach(AgentChoices::dropPictures);
    }
}
