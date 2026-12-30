package com.getpcpanel.alerts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.feedback.FeedbackRefreshEvent;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;
import com.getpcpanel.integration.discord.DiscordSpeakingEvent;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.sleepdetection.PanelsDarkEvent;
import com.getpcpanel.sleepdetection.SleepDetector;

import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.event.Event;

class AlertServiceTest {
    private static final int PERIOD = 1_000;
    private AlertService sut;
    private Device device;
    private Save save;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        device = mock(Device.class);
        when(device.getSerialNumber()).thenReturn("pro");
        when(device.deviceType()).thenReturn(DeviceType.PCPANEL_PRO);
        when(device.descriptor()).thenReturn(DescriptorFactory.forType(DeviceType.PCPANEL_PRO));
        save = new Save();
        place(save, List.of(new NotificationAlert(AlertTrigger.TASKBAR_FLASH, "discord.exe", "knob:0", "#ff0000", true, null, false, null,
                AlertEffect.BLINK, PERIOD, null, null)));
        sut = new AlertService();
        sut.save = mock(SaveService.class);
        when(sut.save.get()).thenReturn(save);
        sut.devices = mock(DeviceHolder.class);
        when(sut.devices.all()).thenReturn(List.of(device));
        sut.micUsage = mock(MicUsage.class);
        sut.notificationWatch = mock(NotificationWatch.class);
        sut.windowTitles = mock(WindowTitles.class);
        sut.alertLighting = mock(AlertLighting.class);
        sut.visualColorsChanged = mock(Event.class);
        sut.alertsLit = mock(Event.class);
        sut.feedbackRefresh = mock(Event.class);
        sut.sleep = mock(SleepDetector.class);
        sut.baseLayer = mock(BaseLayerService.class);
        when(sut.baseLayer.effectiveLighting(any(), any())).thenAnswer(i -> i.getArgument(1));
        sut.conditionLights = new ConditionLights();
        sut.conditionStates = mock(ConditionStates.class);
    }

    /** Puts {@code alerts} on the controls of device "pro" they name in their target, for every profile. */
    private static void place(Save save, List<NotificationAlert> alerts) {
        var deviceSave = save.getDevices().computeIfAbsent("pro", serial -> new DeviceSave());
        var byControl = new LinkedHashMap<String, List<NotificationAlert>>();
        for (var i = 0; i < alerts.size(); i++) {
            var alert = alerts.get(i);
            byControl.computeIfAbsent(alert.target(), t -> new ArrayList<>()).add(alert.withTarget(null).withId("a" + i));
        }
        deviceSave.setNotifications(byControl);
    }

    /** Ticks through two blink periods: the light goes on and off four times. */
    private void blink() {
        sut.preview(0);
        for (var now = 0L; now < 2 * PERIOD; now += PERIOD / 2) {
            sut.tick(now);
        }
    }

    @Test
    void aBlinkRelightsThePanelWhileLit() {
        blink();
        verify(device, atLeastOnce()).relight();
    }

    @Test
    void aBlinkSendsNothingWhileThePanelsAreDark() {
        sut.onPanelsDark(new PanelsDarkEvent(true, true));
        blink();
        verify(device, never()).relight();
        verify(device, never()).setLighting(any(), anyBoolean());
        verify(sut.sleep, never()).showDarkFrame(anyString());
    }

    @Test
    void whileLockedWithTheToggleOnABlinkShowsOnTheDarkPanel() {
        save.setNotificationLightsWhileLocked(true);
        sut.onPanelsDark(new PanelsDarkEvent(true, true));
        blink();
        verify(sut.sleep, atLeastOnce()).showDarkFrame("pro");
        verify(device, never()).relight();
    }

    @Test
    void whileAsleepNothingIsShownEvenWithTheToggleOn() {
        save.setNotificationLightsWhileLocked(true);
        sut.onPanelsDark(new PanelsDarkEvent(true, false));
        blink();
        verify(sut.sleep, never()).showDarkFrame(anyString());
        verify(device, never()).relight();
    }

    @Test
    void itShowsOnDarkPanelsOnlyWithTheToggleOn() {
        assertFalse(sut.showsWhileDark());
        save.setNotificationLightsWhileLocked(true);
        assertTrue(sut.showsWhileDark());
    }

    @Test
    void theBlinkRelightsAgainOnceLit() {
        sut.onPanelsDark(new PanelsDarkEvent(true, true));
        blink();
        sut.onPanelsDark(new PanelsDarkEvent(false, true));
        sut.tick(2L * PERIOD); // the light comes on again
        verify(device, atLeastOnce()).relight();
    }

    @Test
    void nothingIsSentAfterShutdown() {
        sut.onShutdown(new ShutdownEvent());
        blink();
        verify(device, never()).relight();
        verify(sut.alertLighting, never()).update(any(), anyBoolean());
    }

    @Test
    void aLitLightCarriesTheAlertsOwnBrightness() {
        place(save, List.of(new NotificationAlert(AlertTrigger.TASKBAR_FLASH, "discord.exe", "knob:0", "#ff0000", false, null, false, null,
                AlertEffect.STEADY, PERIOD, null, null, null, 100)));
        sut.preview(0);
        sut.tick(0);
        var override = sut.getOverrideColorProvider().getDialOverride("pro", 0).orElseThrow();
        assertEquals("#ff0000", override.getColor1());
        assertEquals(100, override.getOverrideBrightness());
    }

    @Test
    void aBlinkKeepsItsLightInTheSecondHalf() {
        sut.preview(0);
        sut.tick(PERIOD / 2);
        var override = sut.getOverrideColorProvider().getDialOverride("pro", 0).orElseThrow();
        assertEquals("#000000", override.getColor1());
        assertNull(override.getOverrideBrightness(), "follows the panel");
    }

    @Test
    void aFailureToReadWindowTitlesIsReportedNotThrown() {
        var save = new Save();
        place(save, List.of(new NotificationAlert(AlertTrigger.WINDOW_TITLE, "", "knob:0", "#ff0000", false, null, false, null,
                null, null, "ringing", null)));
        when(sut.save.get()).thenReturn(save);
        sut.tick(0);
        when(sut.windowTitles.titles()).thenThrow(new IllegalStateException("no windows")).thenReturn(Map.of("teams", List.of("Call ringing")));

        assertTrue(sut.pollTitlesOnce(false), "still reading");
        assertEquals("java.lang.IllegalStateException: no windows", sut.titleFailure, "reported, once at warning level");
        assertTrue(sut.pollTitlesOnce(true));
        assertNull(sut.titleFailure, "a good read clears it");
    }

    /** Gives the slider a condition of the device's profile that shows {@code color}. */
    private Profile withCondition(String color) {
        var profile = new Profile("p", DeviceType.PCPANEL_PRO);
        profile.getLightingConfig().setLightingMode(LightingMode.CUSTOM);
        profile.getLightingConfig().sliderLabelConfigs()[0].setFollowSlider(true);
        profile.setNotifications(Map.of("slider:0", List.of(
                NotificationAlert.builder().trigger(AlertTrigger.CONDITION).condition("obs.streaming").color(color).id("c").build())));
        when(device.lightingConfig()).thenReturn(profile.getLightingConfig());
        var deviceSave = new DeviceSave();
        deviceSave.getProfiles().add(profile);
        deviceSave.setCurrentProfileName("p");
        save.getDevices().put("pro", deviceSave);
        return profile;
    }

    /** Has the lines of {@code trigger} be so, or not. */
    private void so(AlertTrigger trigger, boolean so) {
        when(sut.conditionStates.lit(any(), eq(trigger))).thenAnswer(i -> {
            List<NotificationAlert> lines = i.getArgument(0);
            var result = new LinkedHashMap<Integer, AlertEffect>();
            for (var n = 0; so && n < lines.size(); n++) {
                if (lines.get(n).trigger() == trigger && "pro|slider:0".equals(lines.get(n).target())) {
                    result.put(n, AlertEffect.STEADY);
                }
            }
            return result;
        });
    }

    @Test
    void aConditionColorsItsLightAndTheLabelThatFollowsItBelowTheVisualizer() {
        withCondition("#00ff00");
        so(AlertTrigger.CONDITION, true);
        sut.tick(0);

        assertTrue(sut.getOverrideColorProvider().getSliderOverride("pro", 0).isEmpty(), "that place is for notifications");
        assertEquals("#00ff00", sut.conditionLights.holder().getSliderOverride("pro", 0).orElseThrow().getColor1());
        assertEquals("#00ff00", sut.conditionLights.holder().getSliderLabelOverride("pro", 0).orElseThrow().getColor());

        so(AlertTrigger.CONDITION, false);
        sut.tick(1_000);
        assertTrue(sut.conditionLights.holder().getSliderOverride("pro", 0).isEmpty());
        assertTrue(sut.conditionLights.holder().getSliderLabelOverride("pro", 0).isEmpty());
    }

    @Test
    void aMuteCountsAtOnceAndByItselfWithoutTicking() {
        withCondition("#00ff00").setNotifications(Map.of());
        assertEquals(AlertService.UNTIL_WOKEN, sut.tick(0));

        so(AlertTrigger.MUTED, true);
        assertEquals(AlertService.UNTIL_WOKEN, sut.tick(1), "nothing was told");
        assertTrue(sut.conditionLights.holder().getSliderOverride("pro", 0).isEmpty());

        sut.statesChanged();
        assertEquals(AlertService.UNTIL_WOKEN, sut.tick(2));
        assertEquals("#FF0000", sut.conditionLights.holder().getSliderOverride("pro", 0).orElseThrow().getColor1());
    }

    @Test
    void aConditionAboveIsMutedWins() {
        withCondition("#00ff00");
        so(AlertTrigger.CONDITION, true);
        so(AlertTrigger.MUTED, true);
        sut.tick(0);
        assertEquals("#00ff00", sut.conditionLights.holder().getSliderOverride("pro", 0).orElseThrow().getColor1());
    }

    @Test
    void withNoAlertSwitchedOnTheLightsWaitUntilWoken() {
        place(save, List.of());
        assertEquals(AlertService.UNTIL_WOKEN, sut.tick(0));

        place(save, List.of(new NotificationAlert(AlertTrigger.TASKBAR_FLASH, "discord.exe", "knob:0", "#ff0000", false, null, true, null)));
        assertEquals(AlertService.UNTIL_WOKEN, sut.tick(1), "a switched-off alert lights nothing");
    }

    @Test
    void aSwitchedOnAlertKeepsTheLightsTicking() {
        assertTrue(sut.tick(0) > 0);
    }

    @Test
    void removingALitAlertClearsItsLightBeforeWaiting() {
        sut.preview(0);
        sut.tick(0);
        assertTrue(sut.getOverrideColorProvider().getDialOverride("pro", 0).isPresent());

        place(save, List.of());
        assertEquals(AlertService.UNTIL_WOKEN, sut.tick(1));
        assertTrue(sut.getOverrideColorProvider().getDialOverride("pro", 0).isEmpty(), "the light is cleared");
        verify(sut.alertLighting, atLeastOnce()).update(device, false);
    }

    @Test
    void theThreadsWaitWithoutAlertsAndWakeWhenASaveAddsThem() throws InterruptedException {
        place(save, List.of());
        sut.start();
        try {
            assertTrue(eventually(() -> state("notification-lights") == Thread.State.WAITING), "the lights wait");
            assertTrue(eventually(() -> state("notification-lights-titles") == Thread.State.WAITING), "the titles wait");

            place(save, List.of(new NotificationAlert(AlertTrigger.WINDOW_TITLE, "", "knob:0", "#ff0000", false, null, false, null,
                    null, null, "ringing", null)));
            sut.onSave(new SaveService.SaveEvent(save, false));

            assertTrue(eventually(() -> state("notification-lights") == Thread.State.TIMED_WAITING), "the lights tick again");
            assertTrue(eventually(() -> mockingDetails(sut.windowTitles).getInvocations().stream()
                                                                         .anyMatch(i -> i.getMethod().getName().equals("titles"))), "the titles are read");
        } finally {
            sut.stop();
        }
    }

    private static Thread.State state(String name) {
        return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals(name)).findFirst()
                     .map(Thread::getState).orElse(Thread.State.TERMINATED);
    }

    private static boolean eventually(BooleanSupplier condition) throws InterruptedException {
        var deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(20);
        }
        return condition.getAsBoolean();
    }

    @Test
    void someoneTalkingIsLookedAtBeforeTheNextPoll() {
        place(save, List.of(new NotificationAlert(AlertTrigger.CONDITION, null, "knob:0", "#ff0000", false, null, false, null, null, null, null, null)
                .toBuilder().condition("discord.selfSpeaking").build()));
        when(sut.conditionStates.lit(any(), eq(AlertTrigger.CONDITION))).thenReturn(Map.of());
        sut.tick(10_000);
        sut.tick(10_010);
        verify(sut.conditionStates, times(1)).lit(any(), eq(AlertTrigger.CONDITION));
        sut.onSpeaking(new DiscordSpeakingEvent());
        sut.tick(10_020);
        verify(sut.conditionStates, times(2)).lit(any(), eq(AlertTrigger.CONDITION));
    }

    /** A light that is off while muted and on otherwise: its "Is muted" line turns it off. */
    @ParameterizedTest
    @EnumSource(value = AlertEffect.class, names = { "OFF", "BLINK" })
    void aMutedLineSaysWhatTheLightDoesWhileMuted(AlertEffect effect) {
        place(save, List.of(NotificationAlert.builder().trigger(AlertTrigger.MUTED).target("control:3").effect(effect).build()));
        when(sut.conditionStates.lit(any(), eq(AlertTrigger.MUTED))).thenReturn(Map.of(0, AlertEffect.STEADY));
        sut.tick(0);
        assertTrue(sut.hasList("pro", 3));
        assertEquals(effect, sut.showingOn("pro", 3).orElseThrow().effect());

        when(sut.conditionStates.lit(any(), eq(AlertTrigger.MUTED))).thenReturn(Map.of());
        sut.statesChanged();
        sut.tick(1);
        assertTrue(sut.showingOn("pro", 3).isEmpty(), "otherwise the light is as set");
    }

    /** A display shows the count, title and text of the notification, so those changing is a change of what it shows. */
    @Test
    void anotherTextOfTheNotificationADisplayShowsRefreshesIt() {
        place(save, List.of(new NotificationAlert(AlertTrigger.NOTIFICATION, "discord", "control:3", "#ff0000", true, null, false, null,
                AlertEffect.STEADY, PERIOD, null, null)));
        var info = new HashMap<String, NotificationWatch.Info>();
        when(sut.notificationWatch.notifications()).thenAnswer(i -> Map.copyOf(info));
        info.put("discord", new NotificationWatch.Info(1, 1, "Alice", "Hi"));
        sut.tick(100_000);
        info.put("discord", new NotificationWatch.Info(2, 2, "Bob", "Hello"));
        sut.tick(110_000);
        verify(sut.feedbackRefresh, times(1)).fire(new FeedbackRefreshEvent("pro"));

        sut.tick(120_000);
        verify(sut.feedbackRefresh, times(1)).fire(any());

        info.put("discord", new NotificationWatch.Info(2, 3, "Bob", "Hello"));
        sut.tick(130_000);
        verify(sut.feedbackRefresh, times(2)).fire(any());
    }
}
