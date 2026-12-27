package com.getpcpanel.integration.mqtt;

import com.getpcpanel.template.LazyMap;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;

import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** {@code {{ mqtt.… }}}: the connection, and the last message on a topic. */
@ApplicationScoped
public class MqttTemplateNamespace implements TemplateNamespace {
    private static final long FIRST_MS = 500;

    @Inject
    MqttService mqtt;
    @Inject
    MqttTopics topics;

    @Override
    public String name() {
        return "mqtt";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Override
    public Object root(TemplateScope scope) {
        return new Root(mqtt, topics);
    }

    @Override
    public boolean awaitAsked() {
        return topics.awaitNew(FIRST_MS);
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("MQTT: connection and messages")
    public static final class Root {
        private final MqttService mqtt;
        private final MqttTopics topics;

        Root(MqttService mqtt, MqttTopics topics) {
            this.mqtt = mqtt;
            this.topics = topics;
        }

        @TemplateDoc("Whether it is connected")
        public boolean isConnected() {
            return mqtt.isConnected();
        }

        @TemplateDoc("The last message on a topic, such as get('home/door')")
        public LazyMap<String> getTopic() {
            return LazyMap.open(topics::known, topics::message);
        }
    }
}
