package com.getpcpanel.template.rest.dto;

import java.util.List;

import javax.annotation.Nullable;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * @param output      the rendered text
 * @param literalTags {@code {{ … }}} tags that stayed text because they are not a known variable or function
 * @param error       why a section structure was ignored or the render failed
 * @param verdict     what a condition says: {@code on}, {@code blink} or {@code off}; null for a text
 * @param parts       the values a condition goes by, with what they are now; empty for a text
 * @param problems    the mistakes in it, each with a fix where there is a likely one
 * @param digits      a display of digits' text as it stands there, as {@link com.getpcpanel.device.feedback.ShownText#digits}; null for any other
 */
@RegisterForReflection(targets = { TemplatePreviewDto.class, String[].class, TemplatePartDto.class, TemplatePartDto[].class, TemplateProblemDto.class, TemplateProblemDto[].class })
public record TemplatePreviewDto(String output, List<String> literalTags, @Nullable String error, @Nullable String verdict,
                                 List<TemplatePartDto> parts, List<TemplateProblemDto> problems, @Nullable List<Integer> digits) {
    public TemplatePreviewDto(String output, List<String> literalTags, @Nullable String error, @Nullable String verdict, List<TemplatePartDto> parts,
            List<TemplateProblemDto> problems) {
        this(output, literalTags, error, verdict, parts, problems, null);
    }
}
