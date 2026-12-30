package com.getpcpanel.integration.mqtt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.template.TestTemplates;
import com.getpcpanel.util.concurrent.AskedReader;

import jakarta.enterprise.event.Event;

class MqttTopicsTest {
    private final Map<String, Consumer<byte[]>> watched = new HashMap<>();
    private AtomicLong now;
    private MqttTopics topics;

    @BeforeEach
    void setUp() {
        watched.clear();
        now = new AtomicLong();
        topics = new MqttTopics();
        topics.clock = now::get;
        topics.mqtt = new MqttService() {
            @Override
            public void watch(Object owner, String topic, Consumer<byte[]> consumer) {
                watched.put(topic, consumer);
            }

            @Override
            public void unwatch(Object owner, String topic) {
                watched.remove(topic);
            }
        };
    }

    @Test
    void aTopicIsFollowedWhileAskedFor() {
        assertNull(topics.message("home/temp"));
        watched.get("home/temp").accept("21.5".getBytes());
        assertEquals("21.5", topics.message("home/temp"));
        assertEquals(List.of("home/temp"), topics.known());

        now.addAndGet(AskedReader.KEEP_MS);
        topics.letGo();
        assertEquals(1, watched.size());
        now.addAndGet(1);
        topics.letGo();
        assertEquals(Map.of(), watched, "nothing asked for a minute");
    }

    @Test
    @SuppressWarnings("unchecked")
    void anotherMessageIsToldOnce() {
        topics.changed = mock(Event.class);
        topics.message("home/temp");
        watched.get("home/temp").accept("21".getBytes());
        watched.get("home/temp").accept("21".getBytes());
        verify(topics.changed, times(1)).fire(new StateChangedEvent(Source.mqtt));

        watched.get("home/temp").accept("22".getBytes());
        verify(topics.changed, times(2)).fire(new StateChangedEvent(Source.mqtt));
    }

    @Test
    void aMessageComparesAsANumber() {
        topics.message("home/temp");
        watched.get("home/temp").accept("21.5".getBytes());
        var roots = Map.<String, Object>of("mqtt", new MqttTemplateNamespace.Root(topics.mqtt, topics));
        assertEquals("true", TestTemplates.render("{{ mqtt.topic.get('home/temp') > 9 }}", roots));
        assertEquals("false", TestTemplates.render("{{ mqtt.topic.get('home/temp') < 9 }}", roots));
        assertEquals("false", TestTemplates.render("{{ mqtt.topic.get('home/door') > 9 }}", roots));
    }

    @Test
    void everyReaderOfATopicGetsItsMessages() throws Exception {
        var service = new MqttService();
        var got = new ArrayList<String>();
        service.watch("a", "t", p -> got.add("a"));
        service.watch("a", "t", p -> got.add("again"));
        service.watch("b", "t", p -> got.add("b"));
        service.deliver("t", "t", new MqttMessage("x".getBytes()));
        assertEquals(List.of("a", "b"), got.stream().sorted().toList());

        got.clear();
        service.unwatch("a", "t");
        service.deliver("t", "t", new MqttMessage("x".getBytes()));
        assertEquals(List.of("b"), got);
    }
}
