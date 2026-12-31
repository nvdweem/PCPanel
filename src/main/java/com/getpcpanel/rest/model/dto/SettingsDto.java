package com.getpcpanel.rest.model.dto;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.commands.curve.Curves;
import com.getpcpanel.appwindow.UiTheme;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServer;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.dto.CurveDefinition;
import com.getpcpanel.integration.volume.FocusVolumeOverride;
import com.getpcpanel.integration.mqtt.dto.MqttSettings;
import com.getpcpanel.integration.osc.dto.OSCConnectionInfo;
import com.getpcpanel.integration.volume.overlay.OverlayPosition;
import com.getpcpanel.integration.volume.overlay.OverlayTheme;
import com.getpcpanel.shortcuts.GlobalShortcut;
import com.getpcpanel.util.SecretMasking;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class SettingsDto {
    // General
    private boolean mainUIIcons;
    private boolean openBrowserOnStartup;
    private boolean appWindow;
    @Nullable private UiTheme theme;
    private boolean startupVersionCheck;
    private boolean checkForPreReleases;
    private boolean autoUpdate;
    private boolean forceVolume;
    private boolean newAppsAtDialLevel;
    private List<String> newAppsAtDialLevelExceptions;
    private boolean sleepDetectionEnabled;
    private boolean visualizerWhileLocked;
    private boolean notificationLightsWhileLocked;
    private boolean windowTitles;
    private Long dblClickInterval;
    private long holdInterval;
    private boolean softTakeoverKnobs;
    private boolean softTakeoverSliders;
    private boolean startupAnimation;
    private boolean preventClickWhenDblClick;
    private boolean skipControlledFocusApps;
    private List<FocusVolumeOverride> focusVolumeOverrides;
    private List<GlobalShortcut> shortcuts;
    /** The whole picker-visible library: the built-ins, then the user's own. */
    private List<CurveDefinition> curves;
    @Nullable private Integer preventSliderTwitchDelay;
    @Nullable private Integer sliderRollingAverage;
    @Nullable private Integer sendOnlyIfDelta;
    private boolean workaroundsOnlySliders;

    // OBS
    private boolean obsEnabled;
    private String obsAddress;
    private String obsPort;
    private String obsPassword;

    // VoiceMeeter
    private boolean voicemeeterEnabled;
    private String voicemeeterPath;

    // Stream Deck
    private boolean streamDeckEnabled;

    // OSC
    private boolean oscEnabled;
    private Integer oscListenPort;
    private List<OSCConnectionInfo> oscConnections;

    // Overlay
    private boolean overlayEnabled;
    private boolean overlayUseLog;
    private boolean overlayShowNumber;
    private OverlayTheme overlayTheme;
    private OverlayTheme overlayControlsTheme;
    private String overlayLightBackgroundColor;
    private String overlayLightTextColor;
    private String overlayLightBarColor;
    private String overlayLightBarBackgroundColor;
    private String overlayLightTakeoverMarkerColor;
    private String overlayBackgroundColor;
    private String overlayTextColor;
    private String overlayBarColor;
    private String overlayBarBackgroundColor;
    private int overlayWindowCornerRounding;
    @Nullable private Integer overlayBarHeight;
    @Nullable private Integer overlayBarCornerRounding;
    @Nullable private Integer overlayKnobSize;
    @Nullable private Integer overlayTakeoverMarkerWidth;
    @Nullable private String overlayTakeoverMarkerColor;
    @Nullable private Integer overlayTakeoverMarkerHeight;
    @Nullable private Integer overlayTakeoverMarkerRounding;
    private boolean overlayTakeoverText;
    @Nullable private OverlayPosition overlayPosition;
    @Nullable private Integer overlayPadding;
    @Nullable private Integer overlaySeconds;
    private boolean overlayShowAppName;
    @Nullable private Integer overlayTextSize;
    @Nullable private Integer overlayIconSize;
    @Nullable private Integer overlayElementGap;
    @Nullable private Integer overlayWidth;
    @Nullable private Integer overlayContentPadding;
    private boolean overlayShowIcon;
    private boolean overlayBarFollowsLight;
    @Nullable private String overlayFontFamily;
    private boolean overlayFontBold;
    private boolean overlayButtonFeedback;
    private boolean overlayDrawnByDesktop;
    private MqttSettings mqtt;

    // Home Assistant
    private List<HomeAssistantServer> homeAssistantServers;
    @Nullable private Integer homeAssistantDebounceMs;

    public static SettingsDto from(Save save) {
        var dto = new SettingsDto();
        dto.mainUIIcons = save.isMainUIIcons();
        dto.openBrowserOnStartup = save.isOpenBrowserOnStartup();
        dto.appWindow = save.isAppWindow();
        dto.theme = save.getTheme();
        dto.startupVersionCheck = save.isStartupVersionCheck();
        dto.checkForPreReleases = save.isCheckForPreReleases();
        dto.autoUpdate = save.isAutoUpdate();
        dto.forceVolume = save.isForceVolume();
        dto.newAppsAtDialLevel = save.effectiveNewAppsAtDialLevel();
        dto.newAppsAtDialLevelExceptions = save.getNewAppsAtDialLevelExceptions();
        dto.sleepDetectionEnabled = save.isSleepDetectionEnabled();
        dto.visualizerWhileLocked = save.isVisualizerWhileLocked();
        dto.notificationLightsWhileLocked = save.isNotificationLightsWhileLocked();
        dto.windowTitles = save.isWindowTitles();
        dto.dblClickInterval = save.getDblClickInterval();
        dto.holdInterval = save.getHoldInterval();
        dto.softTakeoverKnobs = save.isSoftTakeoverKnobs();
        dto.softTakeoverSliders = save.isSoftTakeoverSliders();
        dto.startupAnimation = save.isStartupAnimation();
        dto.preventClickWhenDblClick = save.isPreventClickWhenDblClick();
        dto.skipControlledFocusApps = save.isSkipControlledFocusApps();
        dto.focusVolumeOverrides = save.getFocusVolumeOverrides();
        dto.shortcuts = save.getShortcuts();
        dto.curves = Curves.library(save.getCurves());
        dto.preventSliderTwitchDelay = save.getPreventSliderTwitchDelay();
        dto.sliderRollingAverage = save.getSliderRollingAverage();
        dto.sendOnlyIfDelta = save.getSendOnlyIfDelta();
        dto.workaroundsOnlySliders = save.isWorkaroundsOnlySliders();
        dto.obsEnabled = save.isObsEnabled();
        dto.obsAddress = save.getObsAddress();
        dto.obsPort = save.getObsPort();
        dto.obsPassword = SecretMasking.mask(save.getObsPassword());
        dto.voicemeeterEnabled = save.isVoicemeeterEnabled();
        dto.voicemeeterPath = save.getVoicemeeterPath();
        dto.streamDeckEnabled = save.isStreamDeckEnabled();
        dto.oscEnabled = save.isOscEnabled();
        dto.oscListenPort = save.getOscListenPort();
        dto.oscConnections = save.getOscConnections();
        dto.overlayEnabled = save.isOverlayEnabled();
        dto.overlayUseLog = save.isOverlayUseLog();
        dto.overlayShowNumber = save.isOverlayShowNumber();
        dto.overlayTheme = save.getOverlayTheme();
        dto.overlayControlsTheme = save.getOverlayControlsTheme();
        dto.overlayLightBackgroundColor = save.getOverlayLightBackgroundColor();
        dto.overlayLightTextColor = save.getOverlayLightTextColor();
        dto.overlayLightBarColor = save.getOverlayLightBarColor();
        dto.overlayLightBarBackgroundColor = save.getOverlayLightBarBackgroundColor();
        dto.overlayLightTakeoverMarkerColor = save.getOverlayLightTakeoverMarkerColor();
        dto.overlayBackgroundColor = save.getOverlayBackgroundColor();
        dto.overlayTextColor = save.getOverlayTextColor();
        dto.overlayBarColor = save.getOverlayBarColor();
        dto.overlayBarBackgroundColor = save.getOverlayBarBackgroundColor();
        dto.overlayWindowCornerRounding = save.getOverlayWindowCornerRounding();
        dto.overlayBarHeight = save.getOverlayBarHeight();
        dto.overlayBarCornerRounding = save.getOverlayBarCornerRounding();
        dto.overlayKnobSize = save.getOverlayKnobSize();
        dto.overlayTakeoverMarkerWidth = save.getOverlayTakeoverMarkerWidth();
        dto.overlayTakeoverMarkerColor = save.getOverlayTakeoverMarkerColor();
        dto.overlayTakeoverMarkerHeight = save.getOverlayTakeoverMarkerHeight();
        dto.overlayTakeoverMarkerRounding = save.getOverlayTakeoverMarkerRounding();
        dto.overlayTakeoverText = save.isOverlayTakeoverText();
        dto.overlayPosition = save.getOverlayPosition();
        dto.overlayPadding = save.getOverlayPadding();
        dto.overlaySeconds = save.getOverlaySeconds();
        dto.overlayShowAppName = save.isOverlayShowAppName();
        dto.overlayTextSize = save.getOverlayTextSize();
        dto.overlayIconSize = save.getOverlayIconSize();
        dto.overlayElementGap = save.getOverlayElementGap();
        dto.overlayWidth = save.getOverlayWidth();
        dto.overlayContentPadding = save.getOverlayContentPadding();
        dto.overlayShowIcon = save.isOverlayShowIcon();
        dto.overlayBarFollowsLight = save.isOverlayBarFollowsLight();
        dto.overlayFontFamily = save.getOverlayFontFamily();
        dto.overlayFontBold = save.isOverlayFontBold();
        dto.overlayButtonFeedback = save.isOverlayButtonFeedback();
        dto.overlayDrawnByDesktop = save.isOverlayDrawnByDesktop();
        dto.mqtt = SecretMasking.mask(save.getMqtt());
        dto.homeAssistantServers = SecretMasking.maskHaServers(save.getHomeAssistantServers());
        dto.homeAssistantDebounceMs = save.getHomeAssistantDebounceMs();
        return dto;
    }

    public void applyTo(Save save) {
        save.setMainUIIcons(mainUIIcons);
        save.setOpenBrowserOnStartup(openBrowserOnStartup);
        save.setAppWindow(appWindow);
        save.setTheme(theme);
        save.setStartupVersionCheck(startupVersionCheck);
        save.setCheckForPreReleases(checkForPreReleases);
        save.setAutoUpdate(autoUpdate);
        save.setForceVolume(forceVolume);
        save.setNewAppsAtDialLevel(newAppsAtDialLevel);
        save.setNewAppsAtDialLevelExceptions(newAppsAtDialLevelExceptions);
        save.setSleepDetectionEnabled(sleepDetectionEnabled);
        save.setVisualizerWhileLocked(visualizerWhileLocked);
        save.setNotificationLightsWhileLocked(notificationLightsWhileLocked);
        save.setWindowTitles(windowTitles);
        save.setDblClickInterval(dblClickInterval);
        save.setHoldInterval(holdInterval);
        save.setSoftTakeoverKnobs(softTakeoverKnobs);
        save.setSoftTakeoverSliders(softTakeoverSliders);
        save.setStartupAnimation(startupAnimation);
        save.setPreventClickWhenDblClick(preventClickWhenDblClick);
        save.setSkipControlledFocusApps(skipControlledFocusApps);
        save.setFocusVolumeOverrides(focusVolumeOverrides);
        save.setShortcuts(shortcuts);
        save.setCurves(Curves.userCurves(curves));
        save.setPreventSliderTwitchDelay(preventSliderTwitchDelay);
        save.setSliderRollingAverage(sliderRollingAverage);
        save.setSendOnlyIfDelta(sendOnlyIfDelta);
        save.setWorkaroundsOnlySliders(workaroundsOnlySliders);
        var sameObs = SecretMasking.sameAddress(obsAddress, save.getObsAddress()) && SecretMasking.sameAddress(obsPort, save.getObsPort());
        save.setObsEnabled(obsEnabled);
        save.setObsAddress(obsAddress);
        save.setObsPort(obsPort);
        save.setObsPassword(SecretMasking.unmaskFor(sameObs, obsPassword, save.getObsPassword()));
        save.setVoicemeeterEnabled(voicemeeterEnabled);
        save.setVoicemeeterPath(voicemeeterPath);
        save.setStreamDeckEnabled(streamDeckEnabled);
        save.setOscEnabled(oscEnabled);
        save.setOscListenPort(oscListenPort);
        save.setOscConnections(oscConnections);
        save.setOverlayEnabled(overlayEnabled);
        save.setOverlayUseLog(overlayUseLog);
        save.setOverlayShowNumber(overlayShowNumber);
        save.setOverlayTheme(overlayTheme);
        save.setOverlayControlsTheme(overlayControlsTheme);
        save.setOverlayLightBackgroundColor(overlayLightBackgroundColor);
        save.setOverlayLightTextColor(overlayLightTextColor);
        save.setOverlayLightBarColor(overlayLightBarColor);
        save.setOverlayLightBarBackgroundColor(overlayLightBarBackgroundColor);
        save.setOverlayLightTakeoverMarkerColor(overlayLightTakeoverMarkerColor);
        save.setOverlayBackgroundColor(overlayBackgroundColor);
        save.setOverlayTextColor(overlayTextColor);
        save.setOverlayBarColor(overlayBarColor);
        save.setOverlayBarBackgroundColor(overlayBarBackgroundColor);
        save.setOverlayWindowCornerRounding(overlayWindowCornerRounding);
        save.setOverlayBarHeight(overlayBarHeight);
        save.setOverlayBarCornerRounding(overlayBarCornerRounding);
        save.setOverlayKnobSize(overlayKnobSize);
        save.setOverlayTakeoverMarkerWidth(overlayTakeoverMarkerWidth);
        save.setOverlayTakeoverMarkerColor(overlayTakeoverMarkerColor);
        save.setOverlayTakeoverMarkerHeight(overlayTakeoverMarkerHeight);
        save.setOverlayTakeoverMarkerRounding(overlayTakeoverMarkerRounding);
        save.setOverlayTakeoverText(overlayTakeoverText);
        save.setOverlayPosition(overlayPosition);
        save.setOverlayPadding(overlayPadding);
        save.setOverlaySeconds(overlaySeconds);
        save.setOverlayShowAppName(overlayShowAppName);
        save.setOverlayTextSize(overlayTextSize);
        save.setOverlayIconSize(overlayIconSize);
        save.setOverlayElementGap(overlayElementGap);
        save.setOverlayWidth(overlayWidth);
        save.setOverlayContentPadding(overlayContentPadding);
        save.setOverlayShowIcon(overlayShowIcon);
        save.setOverlayBarFollowsLight(overlayBarFollowsLight);
        save.setOverlayFontFamily(overlayFontFamily);
        save.setOverlayFontBold(overlayFontBold);
        save.setOverlayButtonFeedback(overlayButtonFeedback);
        save.setOverlayDrawnByDesktop(overlayDrawnByDesktop);
        save.setMqtt(SecretMasking.unmask(mqtt, save.getMqtt()));
        save.setHomeAssistantServers(SecretMasking.unmaskHaServers(homeAssistantServers, save.getHomeAssistantServers()));
        save.setHomeAssistantDebounceMs(homeAssistantDebounceMs);
    }
}
