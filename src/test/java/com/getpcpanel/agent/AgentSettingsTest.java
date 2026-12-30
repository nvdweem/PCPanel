package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.volume.overlay.OverlayPosition;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.setup.ControlReferences;
import com.getpcpanel.rest.model.dto.SettingsDto;
import com.getpcpanel.util.image.ArgbImage;

import one.util.streamex.StreamEx;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class AgentSettingsTest {
    private static final ObjectMapper MAPPER = AppLikeMapper.build();
    private static final ActionCatalog CATALOG = new ActionCatalog(MAPPER, List.<Class<? extends Command>>of(), new ControlReferences(List.of()));

    @Test
    void everySettingIsForAgentsOrOnlyForTheUser() {
        var open = CATALOG.group(AgentSettings.GROUP).keySet();
        var undecided = new TreeSet<String>();
        var all = new TreeSet<String>();
        MAPPER.<JsonNode>valueToTree(SettingsDto.from(SaveService.firstSave())).propertyNames().forEach(all::add);
        for (var name : all) {
            var closed = AgentSettings.CURVES.equals(name) || StreamEx.ofKeys(AgentSettings.ONLY_THE_USER).anyMatch(name::startsWith);
            if (closed == open.contains(name)) {
                undecided.add(name);
            }
        }
        assertEquals(new TreeSet<>(), undecided, "Describe a setting agents may change under appSettings in " + ActionCatalog.FILE + ", and put one that stays with the user in ONLY_THE_USER");
        assertTrue(all.containsAll(open));
    }

    @Test
    void whatANewInstallationHasIsAllowed() {
        var settings = MAPPER.createObjectNode();
        var defaults = MAPPER.<JsonNode>valueToTree(SettingsDto.from(SaveService.firstSave()));
        CATALOG.group(AgentSettings.GROUP).keySet().forEach(name -> settings.set(name, defaults.get(name)));
        CATALOG.check(settings, CATALOG.group(AgentSettings.GROUP), "settings");
    }

    @Test
    void namesEveryPlaceOfTheOverlay() {
        var options = new TreeSet<String>();
        CATALOG.group(AgentSettings.GROUP).get("overlayPosition").path("options").propertyNames().forEach(options::add);
        assertEquals(StreamEx.of(OverlayPosition.values()).map(Enum::name).toCollection(TreeSet::new), options);
    }

    @Test
    void thePictureHasTheOverlayOnDarkAndOnLight() {
        var half = new ArgbImage(1, 1, new int[] { 0x80FFFFFF });
        var picture = AgentSettings.onBackgrounds(half);
        assertEquals(0xFF202226, picture.getRGB(0, 0));
        assertEquals(0xFFF4F4F4, picture.getRGB(0, picture.height() - 1));
        var middle = picture.getRGB(picture.width() / 2, picture.height() / 4);
        assertEquals(0xFF, middle >>> 24);
        assertEquals(0x90, middle >> 16 & 0xFF, 1);
    }
}
