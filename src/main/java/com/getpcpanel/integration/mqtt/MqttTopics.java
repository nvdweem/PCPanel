package com.getpcpanel.integration.mqtt;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.util.concurrent.AskedReader;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

/** The last message on each topic a text or condition asks for. A topic is followed from the first ask until nothing asked for a minute. */
@ApplicationScoped
public class MqttTopics {
    /** A topic asked for longer ago without an answer has no message to wait for. */
    private static final long NEW_MS = 1_000;

    @Inject MqttService mqtt;
    @Inject @Nullable Event<StateChangedEvent> changed;
    LongSupplier clock = System::currentTimeMillis;
    private final Map<String, Topic> topics = new ConcurrentHashMap<>();

    private static final class Topic {
        private final long since;
        private volatile long askedAt;
        @Nullable private volatile String message;

        Topic(long now) {
            since = now;
            askedAt = now;
        }
    }

    /** The last message on {@code name}; null when none came in. */
    @Nullable
    public String message(String name) {
        if (StringUtils.isBlank(name)) {
            return null;
        }
        var now = clock.getAsLong();
        var topic = topics.computeIfAbsent(name, n -> {
            var added = new Topic(now);
            mqtt.watch(this, n, payload -> received(added, payload));
            return added;
        });
        topic.askedAt = now;
        return topic.message;
    }

    private void received(Topic topic, byte[] payload) {
        var message = new String(payload, StandardCharsets.UTF_8);
        boolean differs;
        synchronized (this) {
            differs = !message.equals(topic.message);
            topic.message = message;
            notifyAll();
        }
        if (differs) {
            fireChanged();
        }
    }

    private void fireChanged() {
        if (changed != null) {
            changed.fire(new StateChangedEvent(Source.mqtt));
        }
    }

    /** The topics that are followed and had a message. */
    public List<String> known() {
        return topics.entrySet().stream().filter(e -> e.getValue().message != null).map(Map.Entry::getKey).sorted().toList();
    }

    @Scheduled(every = "10s")
    void letGo() {
        var now = clock.getAsLong();
        topics.forEach((name, topic) -> {
            if (now - topic.askedAt > AskedReader.KEEP_MS && topics.remove(name, topic)) {
                mqtt.unwatch(this, name);
            }
        });
    }

    void onSettings(@Observes MqttStatusEvent event) {
        topics.values().forEach(t -> t.message = null); // those of another broker
    }

    /** For a preview: waits at most {@code millis} for the message a broker kept on a topic asked for just now. */
    boolean awaitNew(long millis) {
        var until = System.nanoTime() + millis * 1_000_000;
        var waited = false;
        synchronized (this) {
            while (mqtt.isConnected() && topics.values().stream().anyMatch(t -> t.message == null && clock.getAsLong() - t.since < NEW_MS)) {
                var left = (until - System.nanoTime()) / 1_000_000;
                if (left <= 0) {
                    break;
                }
                waited = true;
                try {
                    wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return waited;
    }
}
