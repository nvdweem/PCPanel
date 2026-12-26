package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.pcpanel.DeviceType;

import io.quarkiverse.mcp.server.Tool;

class AgentGuidelinesTest {
    @Test
    void givesTheGeneralPartAndTheUsersDevices() {
        var pro = AgentGuidelines.of(List.of("pcpanel:PCPANEL_PRO"));
        assertTrue(pro.contains("## Layout") && pro.contains("## Testing") && pro.contains("## PCPanel Pro\n"), pro);
        assertFalse(pro.contains("X-Touch"));
        assertFalse(AgentGuidelines.of(List.of()).contains("## PCPanel Pro"));
    }

    @Test
    void namesDevicesAndToolsThatExist() {
        var kinds = AgentGuidelines.DEVICE_HEADING.matcher(AgentGuidelines.text()).results().map(m -> m.group(2)).toList();
        assertEquals(2, kinds.size());
        for (var kind : kinds) {
            var id = kind.substring(kind.indexOf(':') + 1);
            assertTrue(kind.startsWith("pcpanel:") ? Stream.of(DeviceType.values()).anyMatch(t -> t.name().equals(id))
                    : getClass().getResource("/midi-templates/" + id + ".json") != null, kind);
        }
        Set<String> tools = Stream.of(AgentTools.class.getDeclaredMethods()).filter(m -> m.isAnnotationPresent(Tool.class)).map(m -> m.getAnnotation(Tool.class).name()).collect(Collectors.toSet());
        var named = Pattern.compile("\\b(?:get|set|use|list|describe|run|add)_\\w+").matcher(AgentGuidelines.text()).results().map(r -> r.group()).collect(Collectors.toCollection(TreeSet::new));
        named.removeAll(tools);
        assertTrue(named.isEmpty(), "no such tools: " + named);
    }
}
