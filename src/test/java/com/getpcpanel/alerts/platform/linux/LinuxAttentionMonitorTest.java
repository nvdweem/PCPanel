package com.getpcpanel.alerts.platform.linux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.getpcpanel.alerts.TaskbarFlashEndedEvent;
import com.getpcpanel.alerts.TaskbarFlashEvent;

import jakarta.enterprise.event.Event;

class LinuxAttentionMonitorTest {
    @Test
    void aProgramFlashesOnceForEveryWindowThatStartsAsking() {
        assertEquals(List.of("chat", "mail"), LinuxAttentionMonitor.moreOften(Map.of("mail", 1, "game", 2), Map.of("mail", 2, "game", 2, "chat", 1)));
        assertEquals(List.of(), LinuxAttentionMonitor.moreOften(Map.of("mail", 1), Map.of()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFlashEndsWithTheLastWindowThatAsked() {
        var sut = new LinuxAttentionMonitor();
        sut.eventBus = mock(Event.class);
        sut.tell(Map.of(), Map.of("chat", 2));
        sut.tell(Map.of("chat", 2), Map.of("chat", 1));
        sut.tell(Map.of("chat", 1), Map.of());

        var order = inOrder(sut.eventBus);
        order.verify(sut.eventBus).fire(new TaskbarFlashEvent("chat"));
        order.verify(sut.eventBus).fire(new TaskbarFlashEndedEvent("chat"));
        order.verifyNoMoreInteractions();
    }
}
