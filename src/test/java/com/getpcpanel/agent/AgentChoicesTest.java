package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.display.rest.DisplayResource;
import com.getpcpanel.integration.display.rest.dto.DisplayDto;
import com.getpcpanel.platform.IProcessHelper.RunningProgram;

class AgentChoicesTest {
    private static final List<RunningProgram> PROGRAMS = List.of(
            new RunningProgram(10, 1, "bash", "/bin/bash /snap/other/1/start.sh"),
            new RunningProgram(20, 1, "idea", "/snap/intellij-idea/181/bin/idea"),
            new RunningProgram(30, 1, "java", "/snap/intellij-idea/181/jbr/bin/java -x"),
            new RunningProgram(40, 1, "gnome-text-edit", "/usr/bin/gnome-text-editor --gapplication-service"),
            new RunningProgram(50, 1, "MainThread", "/usr/lib/code/code"));

    @Test
    void findsTheProcessAProgramRunsAs() {
        assertEquals("idea", AgentChoices.processOf("intellij-idea", PROGRAMS));
        assertEquals("gnome-text-edit", AgentChoices.processOf("gnome-text-editor", PROGRAMS));
        assertEquals("MainThread", AgentChoices.processOf("code", PROGRAMS));
        assertNull(AgentChoices.processOf("other", PROGRAMS));
        assertNull(AgentChoices.processOf("intellij-idea", List.of()));
    }

    @Test
    void saysWhenNoSingleMonitorCanBeSwitched() {
        var sut = new AgentChoices();
        sut.displays = mock(DisplayResource.class);
        when(sut.displays.list()).thenReturn(List.of());
        assertEquals(true, sut.note("display.off").contains("leave displays empty"));
        assertNull(sut.note("volume.device"));

        var other = new AgentChoices();
        other.displays = mock(DisplayResource.class);
        when(other.displays.list()).thenReturn(List.of(new DisplayDto("1", "LG")));
        assertNull(other.note("display.off"));
    }

    @Test
    void whatIsGoingOnNowCanBeLeftOutOfAChoice() {
        var mapper = com.getpcpanel.AppLikeMapper.build();
        var sensors = mapper.readTree("[{\"id\": \"cpu\", \"value\": 12}]");
        AgentChoices.dropLive(AgentChoices.Source.sensors, sensors);
        assertEquals("[{\"id\":\"cpu\"}]", sensors.toString());

        var deck = mapper.readTree("{\"state\": \"ready\", \"actions\": [{\"id\": \"a\", \"states\": [\"on\"], \"state\": 0}]}");
        AgentChoices.dropLive(AgentChoices.Source.streamDeck, deck);
        assertEquals("{\"state\":\"ready\",\"actions\":[{\"id\":\"a\",\"states\":[\"on\"]}]}", deck.toString());
    }
}
