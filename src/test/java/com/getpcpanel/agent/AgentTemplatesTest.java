package com.getpcpanel.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.template.TemplateReference;
import com.getpcpanel.template.rest.TemplateResource;
import com.getpcpanel.template.rest.dto.TemplateMatchDto;
import com.getpcpanel.template.rest.dto.TemplatePartDto;
import com.getpcpanel.template.rest.dto.TemplatePreviewDto;
import com.getpcpanel.template.rest.dto.TemplateProblemDto;
import com.getpcpanel.AppLikeMapper;

class AgentTemplatesTest {
    private AgentTemplates sut;

    @BeforeEach
    void setUp() {
        sut = new AgentTemplates();
        sut.mapper = AppLikeMapper.build();
        sut.reference = mock(TemplateReference.class);
        sut.templates = mock(TemplateResource.class);
    }

    @Test
    void startsWithHowToWriteOneAndTheGroups() {
        when(sut.reference.groups()).thenReturn(List.of(new TemplateReference.Group("discord", "Discord", "Your voice state")));
        when(sut.reference.functions()).thenReturn(List.of(new TemplateReference.Function(".upper", "Upper case")));

        var told = sut.describe(null, null, null);

        assertTrue(told.path("howToWrite").asString("").contains("{{"));
        assertEquals("discord", told.path("groups").path(0).path("name").asString(""));
        assertEquals(".upper", told.path("functions").path(0).path("write").asString(""));
    }

    @Test
    void givesTheValuesThereAreAndWhatTheyAreNow() {
        when(sut.reference.find("alice")).thenReturn(List.of());
        when(sut.templates.search(eq("alice"), any(), anyInt(), any(), anyInt()))
                .thenReturn(List.of(new TemplateMatchDto("discord", "Alice", "muted", "discord.user.alice.muted", "value", "Muted", "true")));

        var told = sut.describe("alice", null, null);

        assertFalse(told.path("why").asString("").isEmpty());
        assertEquals("discord.user.alice.muted", told.path("now").path(0).path("write").asString(""));
        assertEquals("true", told.path("now").path(0).path("value").asString(""));
    }

    @Test
    void triesATextAndACondition() {
        when(sut.templates.preview(argThat(r -> r != null && Boolean.FALSE.equals(r.condition())))).thenReturn(new TemplatePreviewDto("Hi Spotify", List.of("{{ x }}"), null, null, List.of(), List.of()));
        when(sut.templates.parts(any())).thenReturn(List.of(new TemplatePartDto("name", "Name", "Spotify"), new TemplatePartDto("media.title", "Title", null)));
        var text = sut.test("Hi {{ name }}", AgentTemplates.Kind.text, null, null, null);
        assertEquals("Hi Spotify", text.path("gives").asString(""));
        assertEquals("Spotify", text.path("values").path(0).path("now").asString(""));
        assertEquals("nothing", text.path("values").path(1).path("now").asString(""));
        assertEquals("{{ x }}", text.path("leftAsText").path(0).asString(""));

        when(sut.templates.preview(argThat(r -> r != null && Boolean.TRUE.equals(r.condition())))).thenReturn(new TemplatePreviewDto("", List.of(), null, "off", List.of(),
                List.of(new TemplateProblemDto("unknown", "mutd", 0, 4, "mutd doesn't exist.", "muted", "Change to muted"))));
        var condition = sut.test("mutd", AgentTemplates.Kind.condition, null, null, null);
        assertEquals("not so now", condition.path("is").asString(""));
        assertEquals("muted", condition.path("mistakes").path(0).path("instead").asString(""));
    }
}
