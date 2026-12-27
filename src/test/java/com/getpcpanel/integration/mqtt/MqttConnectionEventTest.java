package com.getpcpanel.integration.mqtt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.paho.mqttv5.client.MqttDisconnectResponse;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.util.concurrent.Debouncer;

import jakarta.enterprise.event.Event;

class MqttConnectionEventTest {
    @Test
    @SuppressWarnings("unchecked")
    void aConnectionThatComesOrGoesIsTold() {
        var fired = new ArrayList<Object>();
        Event<Object> events = mock(Event.class);
        doAnswer(i -> fired.add(i.getArgument(0))).when(events).fire(any());
        var service = new MqttService();
        service.eventBus = events;
        service.debouncer = mock(Debouncer.class);
        var callback = service.new Callback();
        var changed = new StateChangedEvent(Source.mqtt);

        callback.connectComplete(false, "tcp://localhost");
        assertEquals(List.of(changed), fired);

        callback.disconnected(mock(MqttDisconnectResponse.class));
        assertEquals(List.of(changed, changed), fired);
    }
}
