package com.getpcpanel.template.rest;

import java.util.List;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.alerts.AlertService;
import com.getpcpanel.alerts.ConditionStates;
import com.getpcpanel.alerts.ConditionText;
import com.getpcpanel.alerts.NotificationTemplateNamespace;
import com.getpcpanel.alerts.NotificationVars;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.DialValue;
import com.getpcpanel.commands.curve.CurveService;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.feedback.FeedbackService;
import com.getpcpanel.device.feedback.ShownText;
import com.getpcpanel.profile.BaseLayerService;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.template.TemplateCatalog;
import com.getpcpanel.template.TemplateFunctions;
import com.getpcpanel.template.TemplateInspector;
import com.getpcpanel.template.TemplateScope;
import com.getpcpanel.template.TemplateSearch;
import com.getpcpanel.template.TemplateService;
import com.getpcpanel.template.rest.dto.TemplateCatalogDto;
import com.getpcpanel.template.rest.dto.TemplateMatchDto;
import com.getpcpanel.template.rest.dto.TemplatePartDto;
import com.getpcpanel.template.rest.dto.TemplatePreviewDto;
import com.getpcpanel.template.rest.dto.TemplatePreviewRequestDto;
import com.getpcpanel.util.ValueInterpolator;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

/** The template editor's variable completion and live preview. */
@Path("/api/templates")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class TemplateResource {
    @Inject TemplateService templates;
    @Inject TemplateCatalog catalog;
    @Inject SaveService saveService;
    @Inject BaseLayerService baseLayer;
    @Inject DeviceHolder devices;
    @Inject CurveService curves;
    @Inject FeedbackService feedback;
    @Inject AlertService alerts;
    @Inject ConditionStates conditions;
    @Inject TemplateInspector inspector;
    @Inject TemplateSearch search;

    @GET
    @Path("/catalog")
    public TemplateCatalogDto catalog(@QueryParam("path") @Nullable String path, @QueryParam("serial") @Nullable String serial,
                                      @QueryParam("control") int control, @QueryParam("slot") @Nullable String slot) {
        var normalized = StringUtils.defaultString(path);
        return forNotification(slot, () -> new TemplateCatalogDto(normalized, catalog.children(normalized, scope(serial, control, slot, null, null, null, null))));
    }

    @POST
    @Path("/preview")
    public TemplatePreviewDto preview(TemplatePreviewRequestDto request) {
        var scope = scope(request.serial(), request.control(), request.slot(), request.min(), request.max(), request.formula(), request.curve());
        if (Boolean.TRUE.equals(request.condition())) {
            return condition(StringUtils.defaultString(request.source()), scope);
        }
        var result = forNotification(request.slot(), () -> templates.preview(StringUtils.defaultString(request.source()), scope));
        return new TemplatePreviewDto(result.output(), result.literalTags(), result.error(), null, List.of(),
                inspector.problems(StringUtils.defaultString(request.source()), scope, isRead(request.slot())), digits(request, result.output()));
    }

    /** {@code text} on the digits of the display it is for; null when it is for no such display. */
    @Nullable
    private List<Integer> digits(TemplatePreviewRequestDto request, String text) {
        if (StringUtils.isBlank(request.serial()) || !isDisplay(request.slot())) {
            return null;
        }
        return feedback.outputsOf(request.serial()).map(out -> out.asShown(request.control(), text)).map(ShownText::digits).filter(d -> !d.isEmpty()).orElse(null);
    }

    private static boolean isDisplay(@Nullable String slot) {
        return slot != null && (slot.equals("display") || slot.startsWith(NOTIFICATION_SLOT));
    }

    /** The mistakes in a text or condition, without what it or anything in it is now. */
    public TemplatePreviewDto check(String source, boolean condition) {
        var problems = condition ? inspector.conditionProblems(source, TemplateScope.EMPTY) : inspector.problems(source, TemplateScope.EMPTY, false);
        var result = templates.check(condition ? ConditionText.template(source) : source);
        return new TemplatePreviewDto("", result.literalTags(), result.error(), null, List.of(), problems);
    }

    /** The values the text of {@code request} holds, with what they are now. */
    public List<TemplatePartDto> parts(TemplatePreviewRequestDto request) {
        return inspector.parts(StringUtils.defaultString(request.source()),
                scope(request.serial(), request.control(), request.slot(), request.min(), request.max(), request.formula(), request.curve()));
    }

    /** Whether people read the text as it comes out, on a display or in the overlay, rather than another program. */
    private static boolean isRead(@Nullable String slot) {
        return "overlay".equals(slot) || isDisplay(slot);
    }

    private TemplatePreviewDto condition(String source, TemplateScope scope) {
        var problems = inspector.conditionProblems(source, scope);
        if (source.isBlank()) {
            return new TemplatePreviewDto("", List.of(), null, "off", List.of(), problems);
        }
        var result = templates.preview(ConditionText.template(source), scope);
        var verdict = ConditionText.verdict(result.output());
        return new TemplatePreviewDto(result.output(), result.literalTags(), result.error(),
                verdict == null ? "off" : verdict == AlertEffect.BLINK ? "blink" : "on", inspector.parts(source, scope), problems);
    }

    /** Values anywhere in the variable tree whose name, path or description has every word of {@code q}, the best first. */
    @GET
    @Path("/search")
    public List<TemplateMatchDto> search(@QueryParam("q") @Nullable String q, @QueryParam("serial") @Nullable String serial, @QueryParam("control") int control,
            @QueryParam("slot") @Nullable String slot, @QueryParam("limit") @DefaultValue("40") int limit) {
        return forNotification(slot, () -> search.search(q, scope(serial, control, slot, null, null, null, null), Math.min(limit, 200)));
    }

    /**
     * Runs {@code work} as for the text of a notification when {@code slot} is {@code notification:<trigger>:<id>}: its
     * {@code {{ notification.… }}} are those of the trigger, with the notification's current values.
     */
    private <T> T forNotification(@Nullable String slot, Supplier<T> work) {
        if (slot == null || !slot.startsWith(NOTIFICATION_SLOT)) {
            return work.get();
        }
        var trigger = StringUtils.substringBetween(slot, NOTIFICATION_SLOT, ":");
        var id = StringUtils.substringAfter(slot.substring(NOTIFICATION_SLOT.length()), ":");
        var vars = StringUtils.isBlank(id) ? NotificationVars.NONE : alerts.varsOf(id);
        try {
            AlertTrigger.valueOf(StringUtils.defaultString(trigger));
        } catch (IllegalArgumentException e) {
            trigger = null;
        }
        var withTrigger = new NotificationVars(trigger, vars.app(), vars.count(), vars.title(), vars.text());
        return NotificationTemplateNamespace.with(withTrigger, work);
    }

    /** The slot of a notification's display text: {@code notification:<trigger>:<id>}; it renders as the display's text. */
    static final String NOTIFICATION_SLOT = "notification:";

    /** The scope a template of this control's {@code slot} renders in, from the control's saved actions and current position. */
    private TemplateScope scope(@Nullable String serial, int index, @Nullable String slot, @Nullable Double min, @Nullable Double max, @Nullable String formula,
            @Nullable String curve) {
        if (StringUtils.isBlank(serial)) {
            return TemplateScope.EMPTY;
        }
        if ("condition".equals(slot)) {
            return devices.getDevice(serial).map(d -> conditions.scope(d, index < 0 ? "logo" : "control:" + index)).orElse(TemplateScope.EMPTY);
        }
        // a display's text, the notification's too, renders for the control it belongs with, as a dial
        var display = isDisplay(slot);
        var control = display ? feedback.displayControl(serial, index) : index;
        var kind = display ? "rotate" : StringUtils.defaultIfBlank(slot, "rotate");
        var button = kind.equals("press") || kind.equals("dblpress") || kind.equals("release") || kind.equals("hold");
        var profile = saveService.getProfile(serial).orElse(null);
        Commands commands = profile == null ? null : switch (kind) {
            case "press" -> baseLayer.effectiveButton(serial, profile, control);
            case "dblpress" -> baseLayer.effectiveDblButton(serial, profile, control);
            case "release" -> baseLayer.effectiveReleaseButton(serial, profile, control);
            case "hold" -> baseLayer.effectiveHoldButton(serial, profile, control);
            default -> baseLayer.effectiveDial(serial, profile, control);
        };
        DialValue dial = null;
        DialValue action = null;
        var stepped = !button && devices.getDevice(serial).map(d -> d.sendsSteps(control)).orElse(false);
        if (!button && profile != null && !stepped) { // a control that sends steps has no position to show
            var setting = baseLayer.effectiveKnobSetting(serial, profile, control);
            var raw = devices.getDevice(serial).map(d -> d.getKnobRotation(control)).orElse(0);
            dial = new DialValue(curves.calculatorFor(setting), raw);
            action = StringUtils.isBlank(curve) ? new DialValue(setting, curves.forControl(setting), raw) : new DialValue(setting, curves.resolve(curve), raw);
        }
        Object value;
        if (stepped) { // what its actions set: the level they read back
            var level = commands == null ? null : commands.getCommands().stream().filter(com.getpcpanel.commands.command.LevelReadable.class::isInstance)
                                                       .map(c -> ((com.getpcpanel.commands.command.LevelReadable) c).readLevel(serial, control))
                                                       .filter(java.util.Objects::nonNull).findFirst().orElse(null);
            value = level == null ? null : kind.equals("overlay") ? (Object) Math.round(level * 100f)
                    : TemplateFunctions.normalize(ValueInterpolator.translate(level, min, max, formula));
        } else if (kind.equals("overlay")) {
            value = dial == null ? null : Math.round(dial.shown(commands, 0f, 100f));
        } else {
            var position = action == null ? 1d : action.getValue(null, 0f, 1f);
            value = TemplateFunctions.normalize(ValueInterpolator.translate(position, min, max, formula));
        }
        return new TemplateScope(serial, control, button, commands, dial, value, null);
    }
}
