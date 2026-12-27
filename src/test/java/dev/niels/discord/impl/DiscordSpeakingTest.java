package dev.niels.discord.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.niels.discord.IDiscordRpcListener;
import tools.jackson.databind.json.JsonMapper;

class DiscordSpeakingTest {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private DiscordRpcClientImpl client;
    private List<String> told;

    @BeforeEach
    void setUp() {
        client = new DiscordRpcClientImpl() {
        };
        told = new ArrayList<>();
        client.addListener(new IDiscordRpcListener() {
            @Override
            public void speakingChanged(String userId, boolean speaking) {
                told.add(userId + (speaking ? " starts" : " stops"));
            }
        });
        join("10", "1", "2");
    }

    private void join(String channel, String... users) {
        var data = MAPPER.createObjectNode().put("id", channel);
        var states = data.putArray("voice_states");
        for (var user : users) {
            states.addObject().putObject("user").put("id", user).put("username", "user" + user);
        }
        client.onSelectedVoiceChannel(data);
    }

    private void event(String name, String channel, String user) {
        client.handleEvent(name, MAPPER.createObjectNode().put("channel_id", channel).put("user_id", user));
    }

    @Test
    void followsWhoTalks() {
        event("SPEAKING_START", "10", "1");
        event("SPEAKING_START", "10", "1");
        assertTrue(client.isSpeaking("1"));
        assertFalse(client.isSpeaking("2"));
        event("SPEAKING_STOP", "10", "1");
        assertFalse(client.isSpeaking("1"));
        assertFalse(client.isSpeaking(null));
        assertEquals(List.of("1 starts", "1 stops"), told);
    }

    @Test
    void ignoresAnotherChannel() {
        event("SPEAKING_START", "11", "1");
        assertFalse(client.isSpeaking("1"));
    }

    @Test
    void nobodyTalksOnceTheyOrYouLeft() {
        event("SPEAKING_START", "10", "1");
        event("SPEAKING_START", "10", "2");
        var left = MAPPER.createObjectNode();
        left.putObject("user").put("id", "1");
        client.handleEvent("VOICE_STATE_DELETE", left);
        assertFalse(client.isSpeaking("1"));
        join("10", "2");
        assertTrue(client.isSpeaking("2"), "the same channel read again");
        join("11", "2");
        assertFalse(client.isSpeaking("2"));
        event("SPEAKING_START", "11", "2");
        client.disconnect();
        assertFalse(client.isSpeaking("2"));
    }
}
