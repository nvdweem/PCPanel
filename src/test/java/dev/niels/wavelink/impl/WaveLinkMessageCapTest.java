package dev.niels.wavelink.impl;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.net.http.WebSocket;
import java.nio.CharBuffer;

import org.junit.jupiter.api.Test;

class WaveLinkMessageCapTest {
    @Test
    void aMessageBeyondTheCapDropsTheConnection() {
        var client = mock(WaveLinkClientImpl.class);
        var socket = mock(WebSocket.class);
        var sut = new WaveLinkListener(client);
        var half = CharBuffer.wrap(new char[WaveLinkListener.MAX_MESSAGE_LENGTH / 2 + 1]);

        sut.onText(socket, half.duplicate(), false);
        sut.onText(socket, half.duplicate(), false);

        verify(socket).abort();
        verify(client).markDisconnected();
    }
}
