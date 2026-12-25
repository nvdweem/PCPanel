package com.getpcpanel.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import jakarta.enterprise.event.Event;

class IntegrationStatusServiceTest {
    @Test
    @SuppressWarnings("unchecked")
    void onlyAChangeIsAnnounced() {
        var told = new ArrayList<Map<String, Boolean>>();
        var event = (Event<IntegrationStatusChangedEvent>) mock(Event.class);
        doAnswer(call -> told.add(call.<IntegrationStatusChangedEvent>getArgument(0).connected())).when(event).fire(any());
        var obs = new AtomicBoolean();
        var service = new IntegrationStatusService(Map.of("obs", obs::get, "mqtt", () -> true), event);

        service.check();
        service.check();
        obs.set(true);
        service.check();

        assertEquals(List.of(Map.of("obs", false, "mqtt", true), Map.of("obs", true, "mqtt", true)), told);
    }
}
