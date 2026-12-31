package com.getpcpanel.agent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.volume.overlay.OverlayPreviewRenderer;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.rest.SettingsResource;
import com.getpcpanel.rest.model.dto.SettingsDto;
import com.getpcpanel.util.image.ArgbImage;
import com.getpcpanel.util.image.PngDecoder;
import com.getpcpanel.util.image.PngEncoder;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The settings of PCPanel itself, as far as agents see and change them: the group {@link #GROUP} of {@link ActionCatalog}.
 * Every other setting is in {@link #ONLY_THE_USER}, or it can't be added ({@code AgentSettingsTest}).
 */
@ApplicationScoped
public class AgentSettings {
    static final String GROUP = "appSettings";
    static final String FOCUS_RULES = "focusVolumeOverrides";
    private static final String OVERLAY = "overlay";
    private static final String UPDATES = "Which updates PCPanel looks for and installs";
    private static final String CONNECTIONS = "Connections to other programs and servers, with their addresses and passwords";

    /** What stays with the user, by the start of the setting's name, and what that is. */
    static final Map<String, String> ONLY_THE_USER = Map.ofEntries(
            Map.entry("startupVersionCheck", UPDATES), Map.entry("checkForPreReleases", UPDATES), Map.entry("autoUpdate", UPDATES),
            Map.entry("shortcuts", "Keyboard shortcuts that work in every program"),
            Map.entry("windowTitles", "Whether PCPanel may read the titles of all windows"),
            Map.entry("obs", CONNECTIONS), Map.entry("voicemeeter", CONNECTIONS), Map.entry("streamDeck", CONNECTIONS), Map.entry("osc", CONNECTIONS),
            Map.entry("mqtt", CONNECTIONS), Map.entry("homeAssistantServers", CONNECTIONS));
    /** A setting with tools of its own. */
    static final String CURVES = "curves";

    /** The picture of the overlay: how much is drawn around it, and on what. */
    private static final int MARGIN = 24;
    private static final int SCALE = 2;
    private static final List<Integer> BACKGROUNDS = List.of(0x202226, 0xF4F4F4);

    @Inject ObjectMapper mapper;
    @Inject SaveService saveService;
    @Inject SettingsResource resource;

    /** The settings an agent may change, as stored. */
    ObjectNode now(ActionCatalog catalog) {
        return own(catalog, SettingsDto.from(saveService.get()));
    }

    static List<String> onlyTheUser() {
        return ONLY_THE_USER.values().stream().distinct().sorted().toList();
    }

    /** Checks what an agent sent and fills in its actions; null is a setting's value in a new installation. */
    ObjectNode checked(ActionCatalog catalog, ObjectNode patch) {
        patch.propertyNames().forEach(name -> ONLY_THE_USER.forEach((start, what) -> {
            if (name.startsWith(start)) {
                throw new AgentException(name + " is only for the user to change, in PCPanel's Settings: " + StringUtils.uncapitalize(what));
            }
        }));
        if (patch.has(CURVES)) {
            throw new AgentException("Use save_curve and delete_curve for curves");
        }
        if (patch.isEmpty()) {
            throw new AgentException("Give at least one setting; describe_settings appSettings gives them");
        }
        var result = patch.deepCopy();
        catalog.check(result, catalog.group(GROUP), "settings");
        var defaults = own(catalog, SettingsDto.from(SaveService.firstSave()));
        patch.properties().forEach(e -> {
            if (e.getValue().isNull()) {
                result.set(e.getKey(), defaults.get(e.getKey()));
            }
        });
        with(SettingsDto.from(saveService.get()), result); // refuses what PCPanel can't read before anything is asked or changed
        return result;
    }

    /** Saves {@code checked} settings the way the settings page does. */
    void save(ObjectNode checked) {
        resource.updateSettings(with(SettingsDto.from(saveService.get()), checked));
    }

    /** The overlay as it looks with {@code patch}, on a dark and on a light background. */
    byte[] overlay(ActionCatalog catalog, ObjectNode patch) {
        patch.propertyNames().forEach(name -> {
            if (!name.startsWith(OVERLAY)) {
                throw new AgentException(name + " is not about the overlay");
            }
        });
        var save = new Save();
        with(SettingsDto.from(saveService.get()), patch.isEmpty() ? patch : checked(catalog, patch)).applyTo(save);
        var png = OverlayPreviewRenderer.renderPng(save, 65, "Microsoft Edge", SCALE);
        if (png == null) {
            throw new AgentException("The overlay can't be drawn on this PC");
        }
        return PngEncoder.encode(onBackgrounds(PngDecoder.decode(png)));
    }

    static ArgbImage onBackgrounds(ArgbImage overlay) {
        var width = overlay.width() + 2 * MARGIN;
        var height = overlay.height() + 2 * MARGIN;
        var pixels = new int[width * height * BACKGROUNDS.size()];
        for (var y = 0; y < height * BACKGROUNDS.size(); y++) {
            var background = BACKGROUNDS.get(y / height);
            for (var x = 0; x < width; x++) {
                var ox = x - MARGIN;
                var oy = y % height - MARGIN;
                var inside = ox >= 0 && oy >= 0 && ox < overlay.width() && oy < overlay.height();
                pixels[y * width + x] = inside ? over(overlay.getRGB(ox, oy), background) : 0xFF000000 | background;
            }
        }
        return new ArgbImage(width, height * BACKGROUNDS.size(), pixels);
    }

    private static int over(int color, int background) {
        var alpha = color >>> 24;
        var result = 0xFF;
        for (var shift = 16; shift >= 0; shift -= 8) {
            result = result << 8 | ((color >> shift & 0xFF) * alpha + (background >> shift & 0xFF) * (255 - alpha)) / 255;
        }
        return result;
    }

    private ObjectNode own(ActionCatalog catalog, SettingsDto settings) {
        var all = mapper.<JsonNode>valueToTree(settings);
        var result = new LinkedHashMap<String, JsonNode>();
        catalog.group(GROUP).keySet().forEach(name -> result.put(name, all.path(name)));
        return mapper.createObjectNode().setAll(result);
    }

    private SettingsDto with(SettingsDto settings, ObjectNode changes) {
        ObjectNode tree = mapper.valueToTree(settings);
        tree.setAll(changes);
        try {
            return mapper.treeToValue(tree, SettingsDto.class);
        } catch (JacksonException | IllegalArgumentException e) {
            throw new AgentException("PCPanel can't read this: " + e.getMessage());
        }
    }
}
