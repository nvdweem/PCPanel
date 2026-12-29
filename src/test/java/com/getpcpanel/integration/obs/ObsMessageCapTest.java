package com.getpcpanel.integration.obs;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.net.http.WebSocket;
import java.nio.CharBuffer;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class ObsMessageCapTest {
    @Test
    void aMessageBeyondTheCapDropsTheConnection() {
        var socket = mock(WebSocket.class);
        var sut = new ObsWebSocketClient(JsonMapper.builderWithJackson2Defaults().build(), "", connected -> {
        }, mute -> {
        });
        var half = CharBuffer.wrap(new char[ObsWebSocketClient.MAX_MESSAGE_LENGTH / 2 + 1]);

        sut.onText(socket, half.duplicate(), false);
        sut.onText(socket, half.duplicate(), false);

        verify(socket).abort();
        assertFalse(sut.isConnected());
    }
}
