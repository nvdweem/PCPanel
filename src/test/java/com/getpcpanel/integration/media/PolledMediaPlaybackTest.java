package com.getpcpanel.integration.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.integration.media.MediaPlayback.Session;
import com.getpcpanel.integration.media.MediaPlayback.Status;

import jakarta.enterprise.event.Event;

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

    @Test
    @SuppressWarnings("unchecked")
    void onlyADifferenceIsTold() throws Exception {
        var playing = List.of(new Session("firefox", Status.playing));
        var paused = List.of(new Session("firefox", Status.paused));
        var reads = new AtomicInteger();
        var done = new CountDownLatch(1);
        var told = new CopyOnWriteArrayList<List<Session>>();
        var playback = new PolledMediaPlayback() {
            @Override
            protected List<Session> read() {
                return switch (reads.incrementAndGet()) {
                    case 1, 2, 3 -> List.of(playing.getFirst()); // equal, not the same
                    case 4, 5 -> paused;
                    case 6 -> throw new IllegalStateException("gone");
                    case 7 -> null;
                    default -> {
                        done.countDown();
                        yield List.of();
                    }
                };
            }

            @Override
            long pauseMillis(int failures) {
                return 1;
            }
        };
        Event<StateChangedEvent> event = mock(Event.class);
        doAnswer(i -> told.add(playback.sessions())).when(event).fire(new StateChangedEvent(Source.media));
        playback.changed = event;

        playback.sessions();

        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(List.of(playing, paused, List.of()), told, "told once the new state is readable");
    }
}
