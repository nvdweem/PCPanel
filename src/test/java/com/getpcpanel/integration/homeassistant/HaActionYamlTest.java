package com.getpcpanel.integration.homeassistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Guards the parsing of the pasted Home Assistant action YAML into the {@code domain.service} + flat
 * body the REST API expects: the modern {@code action:} key, the legacy {@code service:} key, the
 * merge of {@code target}/{@code data}, the single-step-of-a-list case, and the invalid-input cases.
 */
@DisplayName("HaActionYaml parsing")
class HaActionYamlTest {
    @Test
    void aToggleOfOneEntityTellsWhichItSwitches() {
        assertEquals("switch.fan", HaActionYaml.toggledEntity("action: switch.toggle\ntarget:\n  entity_id: switch.fan"));
        assertEquals("light.desk", HaActionYaml.toggledEntity("action: homeassistant.toggle\ntarget:\n  entity_id:\n    - light.desk"));
        assertNull(HaActionYaml.toggledEntity("action: light.toggle\ntarget:\n  entity_id: [light.a, light.b]"));
        assertNull(HaActionYaml.toggledEntity("action: light.turn_on\ntarget:\n  entity_id: light.desk"));
        assertNull(HaActionYaml.toggledEntity("action: light.toggle\ntarget:\n  area_id: office"));
        assertNull(HaActionYaml.toggledEntity(null));
    }

    @Test
    @DisplayName("action + target + data → domain/service and a flat merged body")
    void parsesActionTargetData() {
        var parsed = HaActionYaml.parse("""
                action: light.turn_on
                target:
                  entity_id: light.living_room
                data:
                  brightness: 191
                """);
        assertEquals("light", parsed.domain());
        assertEquals("turn_on", parsed.service());
        assertEquals("light.living_room", parsed.data().get("entity_id"));
        assertEquals(191, parsed.data().get("brightness"));
    }

    @Test
    @DisplayName("legacy 'service:' key is accepted")
    void parsesLegacyServiceKey() {
        var parsed = HaActionYaml.parse("service: switch.toggle\nentity_id: switch.fan");
        assertEquals("switch", parsed.domain());
        assertEquals("toggle", parsed.service());
        assertEquals("switch.fan", parsed.data().get("entity_id"));
    }

    @Test
    @DisplayName("a list of action steps uses the first step")
    void parsesFirstOfList() {
        var parsed = HaActionYaml.parse("- action: light.turn_off\n  target:\n    entity_id: light.x\n- action: light.turn_on");
        assertEquals("light", parsed.domain());
        assertEquals("turn_off", parsed.service());
    }

    @Test
    @DisplayName("blank, malformed, or action-less YAML returns null")
    void invalidReturnsNull() {
        assertNull(HaActionYaml.parse(""));
        assertNull(HaActionYaml.parse("   "));
        assertNull(HaActionYaml.parse("data:\n  brightness: 10"));   // no action/service
        assertNull(HaActionYaml.parse("action: noseparator"));       // not domain.service
        assertNull(HaActionYaml.parse(":\n  - ["));                  // not valid YAML
    }

    private static String filled(String before, String value, String after) {
        return HaActionYaml.filledIn(java.util.List.of(com.getpcpanel.template.TemplateSegment.literal(before),
                com.getpcpanel.template.TemplateSegment.value(value), com.getpcpanel.template.TemplateSegment.literal(after)));
    }

    @org.junit.jupiter.api.Test
    void aValueFillsInItsOwnPlace() {
        var quoted = "action: notify.send\ndata:\n  message: \"Now playing ";
        org.junit.jupiter.api.Assertions.assertEquals(quoted + "Song 2\"\n", filled(quoted, "Song 2", "\"\n"));
        org.junit.jupiter.api.Assertions.assertNotNull(filled("action: light.turn_on\ntarget:\n  entity_id: light.desk\ndata:\n  brightness: ", "128", "\n"));
        org.junit.jupiter.api.Assertions.assertNotNull(filled("action: light.turn_on\ntarget:\n  entity_id: light.", "desk", "\n"));
        org.junit.jupiter.api.Assertions.assertNotNull(filled("action: notify.send\ndata:\n  message: ", "", "\n"), "nothing playing");
        org.junit.jupiter.api.Assertions.assertNotNull(filled("action: notify.send\ndata: {message: ", "Song 2", "}\n"));
    }

    @org.junit.jupiter.api.Test
    void aValueCannotMakeItAnotherAction() {
        var quoted = "action: notify.send\ndata:\n  message: \"Now playing ";
        org.junit.jupiter.api.Assertions.assertNull(filled(quoted, "x\"\naction: lock.unlock\ntarget:\n  entity_id: lock.front_door\nz: \"", "\"\n"));
        org.junit.jupiter.api.Assertions.assertNull(filled(quoted, "x\"\naction: \"lock.unlock", "\"\n"), "the same keys, another action");
        org.junit.jupiter.api.Assertions.assertNull(filled("action: notify.send\ndata: {message: ", "x, entity_id: lock.front_door", "}\n"));
        org.junit.jupiter.api.Assertions.assertNull(filled("action: notify.send\ndata:\n  message: ", "{a: b}", "\n"), "a value stays one value");
    }
}
