package com.getpcpanel.integration.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.discord.dto.DiscordAuth;
import com.getpcpanel.integration.discord.dto.DiscordSettings;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

import dev.niels.discord.model.DiscordUser;

/** What the regular check does with a connection Discord has not answered yet, and with an authorization it refuses. */
class DiscordConnectionCheckTest {
    private Save save;
    private boolean ready;
    private int authentications;
    private int disconnects;
    private CompletableFuture<DiscordUser> answer;
    private DiscordService service;

    @BeforeEach
    void setUp() {
        save = new Save();
        save.setDiscord(new DiscordSettings(true, "app", "secret", null));
        save.setDiscordAuth(new DiscordAuth("token", "refresh", null, "rpc", "1", "Me"));
        ready = false;
        authentications = 0;
        disconnects = 0;
        answer = new CompletableFuture<>();
        var saves = mock(SaveService.class);
        when(saves.get()).thenReturn(save);
        service = new DiscordService(saves) {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public boolean isReady() {
                return ready;
            }

            @Override
            public CompletableFuture<DiscordUser> authenticate(String accessToken) {
                authentications++;
                return answer;
            }

            @Override
            public void disconnect() {
                disconnects++;
            }
        };
    }

    @Test
    void waitsForDiscordToAnswerBeforeAuthenticating() {
        service.checkConnection();
        assertEquals(0, authentications);
        assertEquals(0, disconnects);
        ready = true;
        service.checkConnection();
        assertEquals(1, authentications);
    }

    @Test
    void aRefusedAuthorizationIsForgottenAndNotTriedAgain() {
        ready = true;
        service.checkConnection();
        answer.completeExceptionally(new DiscordOAuth.GrantRefusedException("invalid_grant"));
        assertNull(save.getDiscordAuth());
        assertFalse(service.hasStoredAuthorization());
        assertNotNull(service.getLastAuthError());
        service.checkConnection();
        assertEquals(1, authentications);
        assertEquals(0, disconnects);
    }

    @Test
    void anAuthorizationWithoutAnAnswerIsKept() {
        ready = true;
        service.checkConnection();
        answer.completeExceptionally(new TimeoutException());
        assertNotNull(save.getDiscordAuth());
        assertEquals(1, disconnects);
    }
}
