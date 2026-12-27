package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplateRegistry;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class SetupServiceStartersTest {
    @Test
    void aTemplatesSetupNeverShadowsABuiltInOne() throws Exception {
        var service = new SetupService();
        service.mapper = JsonMapper.builderWithJackson2Defaults().build();
        service.templates = mock(MidiTemplateRegistry.class);
        when(service.templates.all()).thenReturn(List.of(MidiTemplate.read("""
                {"formatVersion": 1, "id": "box", "name": "Box", "layout": {"width": 10, "height": 10}, "controls": [],
                 "setups": [{"formatVersion": 1, "id": "everyday-mixer-pro", "name": "Mine", "target": "midi-template:box", "controls": {}}]}""")));

        assertEquals("Everyday mixer", service.mapper.readTree(service.starter("everyday-mixer-pro").orElseThrow()).path("name").asString(""));
        assertEquals("Mine", service.mapper.readTree(service.starter("box:everyday-mixer-pro").orElseThrow()).path("name").asString(""));
    }

    @Test
    void aCarriedCurveNeverRetunesABuiltInOne() {
        var library = new java.util.ArrayList<com.getpcpanel.profile.dto.CurveDefinition>();
        var steep = new com.getpcpanel.profile.dto.CurveDefinition("logarithmic", "Steep", com.getpcpanel.profile.dto.CurveMode.amount, 80, null);
        var plain = new com.getpcpanel.profile.dto.CurveDefinition("logarithmic", "Log", com.getpcpanel.profile.dto.CurveMode.amount,
                com.getpcpanel.commands.curve.AmountCurve.LOG_AMOUNT, null);

        assertEquals("logarithmic-2", SetupService.placeCurve(library, steep));
        assertEquals("logarithmic", SetupService.placeCurve(library, plain), "the built-in as it is");
        assertEquals(java.util.List.of("logarithmic-2"), library.stream().map(com.getpcpanel.profile.dto.CurveDefinition::id).toList());
    }
}
