package com.getpcpanel.alerts.platform.linux;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class LinuxAttentionMonitorTest {
    @Test
    void aProgramFlashesOnceForEveryWindowThatStartsAsking() {
        assertEquals(List.of("chat", "mail"), LinuxAttentionMonitor.moreOften(Map.of("mail", 1, "game", 2), Map.of("mail", 2, "game", 2, "chat", 1)));
        assertEquals(List.of(), LinuxAttentionMonitor.moreOften(Map.of("mail", 1), Map.of()));
    }
}
