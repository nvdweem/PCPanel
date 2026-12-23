package com.getpcpanel.alerts.platform.windows;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class WindowsNotificationWatchTest {
    @Test
    void aToastsTitleAndTextAreItsFirstTexts() {
        var payload = "<toast launch=\"x\"><visual><binding template=\"ToastGeneric\"><text hint-maxLines=\"1\">Anna &amp; Bob</text>"
                + "<text>See you at 8? &lt;3 &#128512;</text><text></text></binding></visual></toast>";
        assertEquals(List.of("Anna & Bob", "See you at 8? <3 \uD83D\uDE00"), WindowsNotificationWatch.texts(payload));
    }

    @Test
    void aToastWithoutTextHasNone() {
        assertEquals(List.of(), WindowsNotificationWatch.texts("<toast><visual><binding template=\"ToastGeneric\"/></visual></toast>"));
        assertEquals(List.of(), WindowsNotificationWatch.texts(null));
    }
}
