package com.getpcpanel.alerts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.dto.NotificationShow;

/** A control with more than one active notification: the top one, or each in turn, at once or flowing. */
class NotificationTurnsTest {
    private static final String LOGO = "pro|logo";
    private static final NotificationAlert GREEN = new NotificationAlert(AlertTrigger.MIC_IN_USE, "", LOGO, "#00FF00", false, null);
    private static final NotificationAlert BLUE = new NotificationAlert(AlertTrigger.MIC_IN_USE, "", LOGO, "#0000FF", false, null);

    private AlertState sut;

    @BeforeEach
    void setUp() {
        sut = new AlertState();
        sut.configure(List.of(GREEN, BLUE));
        sut.onMicUsers(Set.of("obs"), 0);
    }

    @Test
    void theTopOneShowsAndTheOtherWaits() {
        var frame = sut.frame(0);
        assertEquals(Map.of(LOGO, "#00FF00"), frame.colors());
        assertEquals(Set.of(0), frame.showing());
        assertEquals(Set.of(1), frame.waiting());
        assertEquals(Map.of(LOGO, "#00FF00"), sut.frame(10_000).colors(), "it stays the top one");
    }

    @Test
    void allInTurnAtOnceGoesStraightToTheNext() {
        sut.configureShows(Map.of(LOGO, new NotificationShow(true, 2, true)));
        assertEquals(Map.of(LOGO, "#00FF00"), sut.frame(0).colors());
        assertEquals(Set.of(0, 1), sut.frame(0).showing(), "both have a turn");
        assertEquals(Set.of(), sut.frame(0).waiting());
        assertEquals(Map.of(LOGO, "#00FF00"), sut.frame(1_999).colors());
        assertEquals(Map.of(LOGO, "#0000FF"), sut.frame(2_000).colors());
        assertEquals(Map.of(LOGO, "#00FF00"), sut.frame(4_000).colors(), "back to the top");
    }

    @Test
    void allInTurnFlowsIntoTheNextWithinTheTurn() {
        sut.configureShows(Map.of(LOGO, new NotificationShow(true, 2, false)));
        sut.frame(0);
        assertEquals(Map.of(LOGO, "#00ff00"), sut.frame(2_000).colors(), "the flow starts at the color before");
        assertEquals(Map.of(LOGO, "#008080"), sut.frame(2_400).colors(), "halfway");
        assertEquals(Map.of(LOGO, "#0000FF"), sut.frame(2_800).colors(), "done after 0.8 s");
        assertEquals(Map.of(LOGO, "#00FF00"), sut.frame(4_800).colors(), "the next turn started two seconds after the one before, flow included");
    }

    @Test
    void aBlinkFinishesBeforeTheNextShows() {
        sut.configure(List.of(blink(GREEN, 1_500), BLUE));
        sut.configureShows(Map.of(LOGO, new NotificationShow(true, 2, true)));
        sut.frame(0);
        assertEquals(Map.of(LOGO, "#000000"), sut.frame(2_500).colors(), "the second blink is still on its dark half");
        assertEquals(Map.of(LOGO, "#0000FF"), sut.frame(3_000).colors(), "two whole blinks, then the next");
    }

    @Test
    void aPreviewShowsAtOnceOverTheTurns() {
        sut.configureShows(Map.of(LOGO, new NotificationShow(true, 2, true)));
        sut.frame(0);
        sut.preview(1, 5_000);
        assertEquals(Map.of(LOGO, "#0000FF"), sut.frame(100).colors());
    }

    @Test
    void aWindowTitleTellsItsTitleAndTheNumberInIt() {
        sut.configure(List.of(new NotificationAlert(AlertTrigger.WINDOW_TITLE, "", LOGO, "#FF0000", false, null, false, null, null, null, "(*)", null)));
        sut.onTitles(Map.of("outlook", List.of("Inbox (3) - Outlook")), 0);
        var vars = sut.vars(0);
        assertEquals("Inbox (3) - Outlook", vars.title());
        assertEquals(3, vars.count());
        assertEquals("outlook", vars.app());
        assertNull(vars.text());
    }

    @Test
    void aNotificationTellsHowManyWaitAndTheNewest() {
        sut.configure(List.of(new NotificationAlert(AlertTrigger.NOTIFICATION, "WhatsApp.Root.exe", LOGO, "#00FF00", false, null, false, null, null, null, null,
                "5319275a.whatsappdesktop_cv1g1gvanyjgm!app")));
        sut.onNotificationInfo(Map.of("5319275a.whatsappdesktop_cv1g1gvanyjgm!app", new NotificationWatch.Info(7, 3, "Anna", "See you at 8?")), 0);
        var vars = sut.vars(0);
        assertEquals("WhatsApp", vars.app());
        assertEquals(3, vars.count());
        assertEquals("Anna", vars.title());
        assertEquals("See you at 8?", vars.text());
    }

    @Test
    void appNamesAreWhatPeopleCallThem() {
        assertEquals("WhatsApp", AlertState.appName("WhatsApp.Root.exe"));
        assertEquals("Discord", AlertState.appName("C:\\Apps\\Discord.exe"));
        assertEquals("WaveLink", AlertState.appName("Elgato.WaveLink_g54w8ztgkx496"));
        assertNull(AlertState.appName(" "));
    }

    private static NotificationAlert blink(NotificationAlert alert, int periodMs) {
        return new NotificationAlert(alert.trigger(), alert.app(), alert.target(), alert.color(), true, null, false, null, AlertEffect.BLINK, periodMs, null, null);
    }
}
