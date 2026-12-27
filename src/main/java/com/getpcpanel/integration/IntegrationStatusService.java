package com.getpcpanel.integration;

import java.util.Map;
import java.util.function.BooleanSupplier;

import com.getpcpanel.agent.AgentAccess;
import com.getpcpanel.integration.discord.DiscordService;
import com.getpcpanel.integration.mqtt.MqttService;
import com.getpcpanel.integration.obs.OBS;
import com.getpcpanel.integration.osc.OSCService;
import com.getpcpanel.integration.sonar.SonarService;
import com.getpcpanel.integration.voicemeeter.Voicemeeter;
import com.getpcpanel.integration.wavelink.WaveLinkService;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import one.util.streamex.EntryStream;

/**
 * Announces when an integration connects or loses its connection, for the UI. It only compares what each integration
 * already knows about its own connection (for agents: whether one is there), so looking every second contacts no app. Home Assistant and Stream Deck hold no
 * connection: telling whether they answer means asking them, which the UI does while it shows them.
 */
@ApplicationScoped
public class IntegrationStatusService {
    private final Map<String, BooleanSupplier> integrations;
    private final Event<IntegrationStatusChangedEvent> changed;
    private Map<String, Boolean> last = Map.of();

    @Inject
    @SuppressWarnings("java:S107")
    public IntegrationStatusService(OBS obs, Voicemeeter voicemeeter, WaveLinkService waveLink, DiscordService discord, OSCService osc, MqttService mqtt,
            SonarService sonar, AgentAccess agents, Event<IntegrationStatusChangedEvent> changed) {
        this(Map.of("obs", obs::isConnected, "voicemeeter", voicemeeter::isConnected, "wavelink", waveLink::isConnected, "discord", discord::isAuthenticated,
                "osc", osc::isListening, "mqtt", mqtt::isConnected, "sonar", sonar::isReady, "agents", agents::connected), changed);
    }

    IntegrationStatusService(Map<String, BooleanSupplier> integrations, Event<IntegrationStatusChangedEvent> changed) {
        this.integrations = integrations;
        this.changed = changed;
    }

    @Scheduled(every = "1s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void check() {
        var now = EntryStream.of(integrations).mapValues(BooleanSupplier::getAsBoolean).toImmutableMap();
        if (!now.equals(last)) {
            last = now;
            changed.fire(new IntegrationStatusChangedEvent(now));
        }
    }
}
