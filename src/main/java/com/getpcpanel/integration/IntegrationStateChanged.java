package com.getpcpanel.integration;

/**
 * What an integration knows changed: something a template, a light or a level reads from it may now give another answer.
 * Fired after the new state is readable. It says where to look, not what changed, so an observer reads what it needs again.
 *
 * <p>An observer of this type gets every implementation: the events of the integrations that have one of their own, and
 * {@link StateChangedEvent} for every other change. Sources fire it on their own threads, often in bursts, so an
 * observer queues its work and returns.
 */
public interface IntegrationStateChanged {
    enum Source {
        audio, discord, homeAssistant, media, mqtt, obs, sonar, streamDeck, voicemeeter, waveLink
    }

    Source source();
}
