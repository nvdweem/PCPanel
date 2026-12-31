package com.getpcpanel.agent;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;

import javax.annotation.Nullable;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.OverlayResource;
import com.getpcpanel.alerts.AlertResource;
import com.getpcpanel.agent.AgentPlaces.Place;
import com.getpcpanel.commands.curve.CurveService;
import com.getpcpanel.commands.curve.Curves;
import com.getpcpanel.device.VirtualDevices;
import com.getpcpanel.integration.discord.DiscordService;
import com.getpcpanel.integration.discord.rest.DiscordResource;
import com.getpcpanel.integration.display.rest.DisplayResource;
import com.getpcpanel.integration.homeassistant.rest.HomeAssistantResource;
import com.getpcpanel.integration.obs.OBS;
import com.getpcpanel.integration.obs.rest.ObsResource;
import com.getpcpanel.integration.program.apps.InstalledAppScanner;
import com.getpcpanel.integration.program.apps.InstalledApps;
import com.getpcpanel.integration.streamdeck.rest.StreamDeckResource;
import com.getpcpanel.integration.voicemeeter.Voicemeeter;
import com.getpcpanel.integration.voicemeeter.rest.VoiceMeeterResource;
import com.getpcpanel.integration.volume.EverythingElse;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.AudioDevice;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.integration.wavelink.WaveLinkService;
import com.getpcpanel.integration.wavelink.rest.WaveLinkResource;
import com.getpcpanel.platform.IProcessHelper;
import com.getpcpanel.platform.IProcessHelper.RunningProgram;
import com.getpcpanel.platform.process.RunningApps;
import com.getpcpanel.platform.process.WebApps;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.ProfileBanks;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.CurveDefinition;
import com.getpcpanel.sensors.rest.SensorResource;
import com.getpcpanel.template.rest.TemplateResource;
import com.sun.jna.Platform;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** What a field can be set to on this PC right now: apps, audio devices, OBS scenes and so on, as the UI's pickers list them. */
@ApplicationScoped
public class AgentChoices {
    private static final int DISCORD_SECONDS = 10;
    private static final long NOTE_MILLIS = 3_000;
    private static final long DISPLAYS_NANOS = TimeUnit.MINUTES.toNanos(10);
    /** Linux cuts a process's name off here. */
    private static final int PROCESS_NAME = 15;
    /** Pictures the UI shows, which are large and say nothing to an agent. */
    private static final List<String> PICTURES = List.of("image", "icon", "avatar", "avatarUrl");

    /** What there is to list; a field's {@code choices} names one. */
    public enum Source {
        apps, audioDevices, outputDevices, inputDevices, profiles, banks, curves, templateVariables, homeAssistantServers, waveLink, streamDeck,
        displays, brightnessDisplays, sensors, notificationSenders, obsSources, obsScenes, voicemeeterDials, voicemeeterButtons, discordMembers, discordChannels, fonts, virtualDevices
    }

    /** What of a choice is about this moment rather than what there is to choose. */
    private static final Map<Source, String> LIVE = Map.of(Source.apps, "focused", Source.sensors, "value", Source.streamDeck, "state", Source.discordMembers, "inVoice");

    /** What the library Linux desktops play their notification and event sounds with calls itself. */
    private static final String DESKTOP_SOUNDS = "libcanberra";

    private static final String WEB_APP = "A website installed as an app: for opening, closing and apps.running; its sound and focus are its browser's";

    private static final String NO_SINGLE_DISPLAYS = "No monitor can be chosen on its own on this PC; leave displays empty, which switches all of them off";

    @Nullable private CompletableFuture<Boolean> singleDisplays;
    private long displaysAskedAt;

    @Inject ObjectMapper mapper;
    @Inject ISndCtrl sndCtrl;
    @Inject IProcessHelper processes;
    @Inject RunningApps running;
    @Inject SaveService saveService;
    @Inject InstalledAppScanner scanner;
    @Inject OBS obsApp;
    @Inject Voicemeeter voicemeeterApp;
    @Inject WaveLinkService waveLinkService;
    @Inject DiscordService discordService;
    @Inject CurveService curves;
    @Inject AlertResource alerts;
    @Inject ObsResource obs;
    @Inject WaveLinkResource waveLink;
    @Inject VoiceMeeterResource voicemeeter;
    @Inject DiscordResource discord;
    @Inject HomeAssistantResource homeAssistant;
    @Inject StreamDeckResource streamDeck;
    @Inject DisplayResource displays;
    @Inject OverlayResource overlay;
    @Inject SensorResource sensors;
    @Inject TemplateResource templates;
    @Inject AgentDoor door;

    /** {@code place} is only for what belongs to a device, {@code control}, {@code slot} and {@code path} for template variables. */
    public JsonNode list(Source source, @Nullable Place place, @Nullable String control, @Nullable Slot slot, @Nullable String path) {
        var result = mapper.<JsonNode>valueToTree(switch (source) {
            case apps -> apps();
            case audioDevices -> devices(true, true);
            case outputDevices -> devices(true, false);
            case inputDevices -> devices(false, true);
            case profiles -> on(place).device().getProfiles().stream().map(Profile::getName).toList();
            case banks -> ProfileBanks.order(on(place).profile());
            case curves -> curves.library().stream().map(this::curve).toList();
            case templateVariables -> place == null || StringUtils.isBlank(control)
                    ? templates.catalog(path, null, 0, null)
                    : templates.catalog(path, place.serial(), place.control(control), slot == null && showsText(place, place.control(control)) ? "display" : slotName(slot));
            case homeAssistantServers -> homeAssistant.servers();
            case waveLink -> waveLink.listAllDevices();
            case streamDeck -> streamDeck.deck();
            case displays -> displays.list();
            case fonts -> overlay.fonts();
            case virtualDevices -> virtualDevices();
            case brightnessDisplays -> displays.brightness();
            case sensors -> sensors.list();
            case notificationSenders -> alerts.notificationSources();
            case obsSources -> obs.listSources();
            case obsScenes -> obs.listScenes();
            case voicemeeterDials -> voicemeeter.getAdvancedParams();
            case voicemeeterButtons -> voicemeeter.getAdvancedButtonParams();
            case discordMembers -> discord.users();
            case discordChannels -> discord.voiceChannels().toCompletableFuture().completeOnTimeout(List.of(), DISCORD_SECONDS, TimeUnit.SECONDS).join();
        });
        dropPictures(result);
        if (!door.readsValues()) {
            dropLive(source, result);
        }
        return hasNothing(result) ? mapper.createObjectNode().<ObjectNode>set("choices", mapper.createArrayNode()).put("why", whyNothing(source)) : result;
    }

    private static boolean hasNothing(JsonNode node) {
        return node.isNull() || node.isBoolean() || node.isContainer() && StreamSupport.stream(node.spliterator(), false).allMatch(AgentChoices::hasNothing);
    }

    private String whyNothing(Source source) {
        var save = saveService.get();
        return switch (source) {
            case obsSources, obsScenes -> why("OBS Studio", save.isObsEnabled(), obsApp.isConnected());
            case voicemeeterDials, voicemeeterButtons -> why("Voicemeeter", save.isVoicemeeterEnabled(), voicemeeterApp.isConnected());
            case waveLink -> why("Wave Link", waveLinkService.isEnabled(), waveLinkService.isConnected());
            case discordMembers -> discordService.isAuthenticated() ? "The user is in no voice channel, or alone in it" : why("Discord", discordService.settings().enabled(), false);
            case discordChannels -> why("Discord", discordService.settings().enabled(), discordService.isAuthenticated());
            case streamDeck -> why("Stream Deck", save.isStreamDeckEnabled(), false);
            case homeAssistantServers -> "No Home Assistant server is set up in PCPanel's settings";
            case displays -> NO_SINGLE_DISPLAYS;
            case notificationSenders -> "PCPanel saw no notification yet; one that comes in from now on is listed";
            case brightnessDisplays -> "The brightness of no monitor can be set on this PC";
            case banks -> "This profile has no banks; add_bank makes one";
            case virtualDevices -> "There is no virtual device; the user adds one in PCPanel with Add device";
            default -> "There are none on this PC now";
        };
    }

    /** What about an action isn't the same on every PC; null when there is nothing to say. */
    @Nullable
    String note(String action) {
        return "display.off".equals(action) && Boolean.FALSE.equals(hasSingleDisplays()) ? NO_SINGLE_DISPLAYS : null;
    }

    private List<Map<String, String>> virtualDevices() {
        return saveService.get().getDevices().entrySet().stream().filter(device -> VirtualDevices.isVirtual(device.getKey()))
                          .map(device -> Map.of("id", device.getKey(), "name", StringUtils.defaultString(device.getValue().getDisplayName()))).toList();
    }

    /** Whether monitors can be switched one by one here; null while that isn't known, as asking every monitor can take long. */
    @Nullable
    private synchronized Boolean hasSingleDisplays() {
        if (singleDisplays == null || singleDisplays.isDone() && System.nanoTime() - displaysAskedAt > DISPLAYS_NANOS) {
            displaysAskedAt = System.nanoTime();
            singleDisplays = CompletableFuture.supplyAsync(() -> !displays.list().isEmpty());
        }
        try {
            return singleDisplays.get(NOTE_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException | TimeoutException e) {
            return null;
        }
    }

    private static String why(String app, boolean enabled, boolean connected) {
        return !enabled ? app + " is switched off in PCPanel's settings" : !connected ? app + " is switched on, but PCPanel has no connection with it" : app + " is connected and has none";
    }

    private static Place on(@Nullable Place place) {
        if (place == null) {
            throw new AgentException("Say which device this is for");
        }
        return place;
    }

    static boolean showsText(Place place, int index) {
        var layout = place.descriptor().layout();
        return layout != null && layout.items().stream().anyMatch(i -> i.index() == index && i.lines() != null);
    }

    static String slotName(@Nullable Slot slot) {
        return switch (slot == null ? Slot.turn : slot) {
            case turn -> "rotate";
            case press -> "press";
            case doublePress -> "dblpress";
            case hold -> "hold";
            case release -> "release";
        };
    }

    private JsonNode curve(CurveDefinition curve) {
        return mapper.<ObjectNode>valueToTree(curve).put("gives", gives(curve));
    }

    /** What a curve makes of the dial's position, as in "8% at 25%, 27% at 50%, 60% at 75%". */
    static String gives(CurveDefinition definition) {
        var curve = Curves.of(definition);
        return IntStream.of(25, 50, 75).mapToObj(at -> Math.round(curve.apply(at / 100d) * 100) + "% at " + at + "%").collect(Collectors.joining(", "));
    }

    /**
     * The apps running now by executable, with the parts of one that can be set on their own, the installed ones that don't
     * run, and the groups of apps.
     */
    private Object apps() {
        sndCtrl.refreshRunningApplications();
        var names = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        sndCtrl.getRunningApplications().forEach(app -> names.putIfAbsent(app.file().getName(), app.name()));
        var roles = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        roles.putAll(sndCtrl.sessionRoles());
        var programs = processes.programs();
        var focused = focusName(new File(StringUtils.defaultString(sndCtrl.getFocusApplication())).getName());
        var result = new ArrayList<Object>();
        names.forEach((executable, title) -> {
            result.add(runningApp(executable, title, StringUtils.defaultIfBlank(processOf(executable, programs), executable), focused));
            var parts = new ArrayList<>(AppRef.knownRoles(executable));
            roles.getOrDefault(executable, List.of()).stream().filter(r -> !parts.contains(r)).forEach(parts::add);
            parts.forEach(role -> {
                var ref = executable + AppRef.SEPARATOR + role;
                result.add(app(ref, AppRef.label(ref), true));
            });
        });
        // of apps that run one program (Steam and its games), the one named after it gives the name
        var installedApps = new ArrayList<>(InstalledApps.tidy(scanner.scan()));
        installedApps.sort(Comparator.comparing(a -> !StringUtils.containsIgnoreCase(a.name(), FilenameUtils.getBaseName(a.program()))));
        for (var installed : installedApps) {
            var executable = FilenameUtils.getName(installed.program());
            if (StringUtils.isNotBlank(executable) && names.putIfAbsent(executable, installed.name()) == null) {
                if (WebApps.isWebApp(executable)) {
                    var webApp = app(executable, installed.name(), running.runsNow(executable));
                    webApp.put("note", WEB_APP);
                    result.add(webApp);
                    continue;
                }
                var process = processOf(executable, programs);
                result.add(process == null ? app(executable, installed.name(), false) : runningApp(executable, installed.name(), process, focused));
            }
        }
        if (!Platform.isMac()) {
            result.add(app(Platform.isWindows() ? AudioSession.SYSTEM : DESKTOP_SOUNDS, "System sounds and notifications", null));
        }
        for (var group : List.of(EverythingElse.TOKEN, EverythingElse.FOCUS_TOKEN, EverythingElse.ALL_TOKEN)) {
            result.add(app(group, group, null));
        }
        return result;
    }

    /** With the name its process goes by: what {@code focusApp.name} gives, which can differ from the program's. */
    private static Object runningApp(String value, @Nullable String title, String process, String focused) {
        var app = app(value, title, true);
        app.put("focusName", focusName(process));
        if (focusName(process).equalsIgnoreCase(focused)) {
            app.put("focused", true);
        }
        return app;
    }

    private static String focusName(String process) {
        return StringUtils.removeEndIgnoreCase(process, ".exe");
    }

    /** The name of the process that program {@code executable} runs as; null when it doesn't run, or that isn't known here. */
    @Nullable
    static String processOf(String executable, List<RunningProgram> programs) {
        var snap = "/snap/" + executable + "/"; // whose command and program can have different names
        return programs.stream().filter(p -> {
            var file = StringUtils.substringBefore(p.command(), ' ');
            return p.name().equalsIgnoreCase(StringUtils.left(executable, PROCESS_NAME)) || FilenameUtils.getName(file).equalsIgnoreCase(executable) || file.startsWith(snap);
        }).map(RunningProgram::name).findFirst().orElse(null);
    }

    private static Map<String, Object> app(String value, @Nullable String title, @Nullable Boolean running) {
        var app = new LinkedHashMap<String, Object>();
        app.put("value", value);
        app.put("name", StringUtils.defaultIfBlank(title, value));
        if (running != null) {
            app.put("running", running);
        }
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

    static void dropLive(Source source, JsonNode choices) {
        var list = source == Source.streamDeck ? choices.path("actions") : choices;
        if (LIVE.containsKey(source)) {
            list.forEach(choice -> {
                if (choice instanceof ObjectNode object) {
                    object.remove(LIVE.get(source));
                }
            });
        }
    }

    private static void dropPictures(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.remove(PICTURES);
        }
        node.forEach(AgentChoices::dropPictures);
    }
}
