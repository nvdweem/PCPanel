package com.getpcpanel.integration;

/** An {@link IntegrationStateChanged} of a source without an event of its own for the change. */
public record StateChangedEvent(Source source) implements IntegrationStateChanged {
}
