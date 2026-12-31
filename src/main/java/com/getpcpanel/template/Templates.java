package com.getpcpanel.template;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.util.CdiHelper;
import com.getpcpanel.util.ValueInterpolator;

/** Template rendering for code that is not a CDI bean, such as commands. */
public final class Templates {
    private Templates() {
    }

    /**
     * Renders a command's template field with {@code value} as {@code {{ value }}}. Text without tags is returned
     * as-is; if the template engine is unavailable or the render fails, the field falls back to plain
     * {@code {{ value }}} substitution.
     */
    @Nullable
    public static String renderValue(@Nullable String template, TemplateScope scope, double value) {
        if (!TemplateService.hasTags(template)) {
            return template;
        }
        return CdiHelper.getOptionalBean(TemplateService.class)
                        .map(service -> service.render(template, scope.withValue(TemplateFunctions.normalize(value)), () -> ValueInterpolator.interpolate(template, value)))
                        .orElseGet(() -> ValueInterpolator.interpolate(template, value));
    }

    /** Renders a button action's template field as {@link TemplateSegment}s, for a consumer that escapes tag output. */
    public static List<TemplateSegment> renderSegments(String template, TemplateScope scope) {
        if (!TemplateService.hasTags(template)) {
            return List.of(TemplateSegment.literal(template));
        }
        return CdiHelper.getOptionalBean(TemplateService.class)
                        .map(service -> service.renderSegments(template, scope))
                        .orElseGet(() -> List.of(TemplateSegment.literal(template)));
    }

    /** {@link #renderValue} as {@link TemplateSegment}s, for a consumer that must tell what the tags gave from what was written. */
    public static List<TemplateSegment> renderValueSegments(String template, TemplateScope scope, double value) {
        if (!TemplateService.hasTags(template)) {
            return List.of(TemplateSegment.literal(template));
        }
        var segments = CdiHelper.getOptionalBean(TemplateService.class)
                                .map(service -> service.renderSegments(template, scope.withValue(TemplateFunctions.normalize(value))))
                                .orElseGet(() -> List.of(TemplateSegment.literal(template)));
        // as written: the render failed or there is no engine, and the field falls back to plain substitution
        var asWritten = segments.size() == 1 && segments.getFirst().literal() && segments.getFirst().text().equals(template);
        return asWritten ? List.of(TemplateSegment.literal(ValueInterpolator.interpolate(template, value))) : segments;
    }

    /** Renders a template field that has no value of its own (a button action). */
    @Nullable
    public static String render(@Nullable String template, TemplateScope scope) {
        if (!TemplateService.hasTags(template)) {
            return template;
        }
        return CdiHelper.getOptionalBean(TemplateService.class).map(service -> service.render(template, scope, () -> template)).orElse(template);
    }
}
