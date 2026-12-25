package com.getpcpanel.integration.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.media.MediaPlayback.Session;
import com.getpcpanel.integration.media.MediaPlayback.Status;

class PolledMediaPlaybackTest {
    @Test
    void readsAgainAfterFailures() throws Exception {
        var playing = List.of(new Session("Spotify.exe", Status.playing));
        var reads = new AtomicInteger();
        var readAfterSuccess = new CountDownLatch(1);
        var playback = new PolledMediaPlayback() {
            @Override
            protected List<Session> read() {
                return switch (reads.incrementAndGet()) {
                    case 1 -> throw new IllegalStateException("not ready");
                    case 2 -> null;
                    case 3 -> playing;
                    default -> {
                        readAfterSuccess.countDown();
                        yield playing;
                    }
                };
            }

            @Override
            long pauseMillis(int failures) {
                return 1;
            }
        };

        assertEquals(List.of(), playback.sessions());
        assertTrue(readAfterSuccess.await(10, TimeUnit.SECONDS), "it reads on after an exception and a null");
        assertEquals(playing, playback.sessions());
    }

    @Test
    void theFirstAnswerCanBeWaitedFor() {
        var playing = List.of(new Session("firefox", Status.playing));
        var playback = new PolledMediaPlayback() {
            @Override
            protected List<Session> read() throws InterruptedException {
                Thread.sleep(50);
                return playing;
            }
        };

        playback.awaitFirstRead();

        assertEquals(playing, playback.sessions());
    }

    @Test
    void waitsLongerAfterEachFailureUpToAMinute() {
        var playback = new PolledMediaPlayback() {
            @Override
            protected List<Session> read() {
                return List.of();
            }
        };

        assertEquals(1_000, playback.pauseMillis(0));
        assertEquals(2_000, playback.pauseMillis(1));
        assertEquals(4_000, playback.pauseMillis(2));
        assertEquals(60_000, playback.pauseMillis(50));
    }
}
