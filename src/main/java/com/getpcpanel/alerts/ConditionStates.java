package com.getpcpanel.alerts;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.feedback.FeedbackService;
import com.getpcpanel.device.lightshow.LightShow.Layout;
import com.getpcpanel.integration.volume.mutecolor.MuteStates;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.template.TemplateService;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/** Works out which conditions and "Is muted" lines are so, for the devices that are connected. */
@Log4j2
@ApplicationScoped
public class ConditionStates {
    @Inject DeviceHolder devices;
    @Inject BaseLayerService baseLayer;
    @Inject MuteStates mutes;
    @Inject TemplateService templates;
    @Inject Instance<FeedbackService> feedback;

    /** The switched-on lines of {@code trigger} that are so, by position, each with whether it shows steadily or blinks. */
    Map<Integer, AlertEffect> lit(List<NotificationAlert> alerts, AlertTrigger trigger) {
        var result = new HashMap<Integer, AlertEffect>();
        var followed = new HashMap<String, Map<Integer, Commands>>();
        for (var i = 0; i < alerts.size(); i++) {
            var alert = alerts.get(i);
            if (alert.disabled() || alert.trigger() != trigger || alert.target() == null) {
                continue;
            }
            var serial = StringUtils.substringBefore(alert.target(), "|");
            var device = devices.getDevice(serial).orElse(null);
            if (device == null) {
                continue;
            }
            try {
                var control = StringUtils.substringAfter(alert.target(), "|");
                var state = trigger == AlertTrigger.MUTED
                        ? muted(device, control, alert, followed.computeIfAbsent(serial, s -> mutes.followed(s, device.currentProfile())))
                        : ConditionText.verdict(render(alert.condition(), scope(device, control)));
                if (state != null) {
                    result.put(i, state);
                }
            } catch (RuntimeException e) {
                log.debug("Condition of {} failed", alert.target(), e);
            }
        }
        return result;
    }

    @Nullable
    private AlertEffect muted(Device device, String control, NotificationAlert alert, Map<Integer, Commands> followed) {
        var index = index(device, control);
        var template = AlertService.templateIndex(control) >= 0 && StringUtils.isBlank(alert.source());
        var so = template ? Boolean.TRUE.equals(feedback.get().actionState(device.getSerialNumber(), device.currentProfile(), index))
                : mutes.muted(followed.get(index), alert.source());
        return so ? AlertEffect.STEADY : null;
    }

    private String render(@Nullable String condition, TemplateScope scope) {
        return StringUtils.isBlank(condition) ? "" : templates.render(ConditionText.template(condition), scope, () -> "");
    }

    /** What a condition or text of {@code control} is about: a light's press, else the control's dial (or press without one). */
    public TemplateScope scope(Device device, String control) {
        return scope(device.getSerialNumber(), device.currentProfile(), device.descriptor(), index(device, control));
    }

    /** What a condition or text of control {@code index} (-1 for the logo) on {@code profile} is about. */
    public TemplateScope scope(String serial, Profile profile, DeviceDescriptor descriptor, int index) {
        if (index < 0) {
            return new TemplateScope(serial, -1, false, null, null, null, null);
        }
        var dial = baseLayer.effectiveDial(serial, profile, index);
        var press = baseLayer.effectiveButton(serial, profile, index);
        var turns = descriptor.analogInputs().stream().anyMatch(a -> a.index() == index);
        return turns ? new TemplateScope(serial, index, false, Commands.hasCommands(dial) ? dial : press, null, null, null)
                : new TemplateScope(serial, index, true, press, null, null, null);
    }

    /** The control's place among the device's controls; -1 for the logo. */
    static int index(Device device, String control) {
        var number = StringUtils.substringAfter(control, ":");
        if (number.isEmpty()) {
            return -1;
        }
        var n = Integer.parseInt(number);
        return control.startsWith("slider:") ? Layout.of(device.descriptor()).knobs() + n : n;
    }
}
