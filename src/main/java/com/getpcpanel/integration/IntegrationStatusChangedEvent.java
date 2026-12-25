package com.getpcpanel.integration;

import java.util.Map;

/**
 * An integration connected or lost its connection.
 *
 * @param connected every integration that holds a connection, by its settings tab's name, and whether it has one now
 */
public record IntegrationStatusChangedEvent(Map<String, Boolean> connected) {
}
