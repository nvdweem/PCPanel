package com.getpcpanel.integration.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.template.TestTemplates;

import dev.niels.discord.model.DiscordUser;
import dev.niels.discord.model.DiscordVoiceUser;

class DiscordTemplateNamespaceTest {
    private final DiscordService discord = mock(DiscordService.class);

    private String render(String template) {
        var namespace = new DiscordTemplateNamespace();
        namespace.discord = discord;
        return TestTemplates.render(template, Map.of("discord", namespace.root(TemplateScope.EMPTY)));
    }

    @Test
    void tellsWhoTalks() {
        when(discord.isAuthenticated()).thenReturn(true);
        when(discord.getSelfUser()).thenReturn(new DiscordUser("1", "me", "Me"));
        when(discord.getVoiceUsers()).thenReturn(List.of(new DiscordVoiceUser("1", "me", "Me", null, 100, false), new DiscordVoiceUser("2", "bob", "Bob", null, 100, false),
                new DiscordVoiceUser("3", "alice", "Alice", null, 100, false)));
        when(discord.isSpeaking("1")).thenReturn(true);

        assertEquals("true false []", render("{{ discord.selfSpeaking }} {{ discord.someoneSpeaking }} [{{ discord.speakers }}]"));

        when(discord.isSpeaking("2")).thenReturn(true);
        when(discord.isSpeaking("3")).thenReturn(true);
        assertEquals("true [Alice, Bob] true", render("{{ discord.someoneSpeaking }} [{{ discord.speakers }}] {{ discord.user.bob.speaking }}"));
    }

    @Test
    void nobodyTalksWithoutAConnection() {
        assertEquals("[] []", render("[{{ discord.someoneSpeaking }}] [{{ discord.speakers }}]"));
    }
}
