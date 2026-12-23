package com.getpcpanel.alerts;

import java.util.List;

/**
 * The notifications showing changed: {@code showing} are the ids of those that show (or have a turn), {@code waiting}
 * those that are active under one that shows.
 */
public record AlertsLitEvent(List<String> showing, List<String> waiting) {
}
