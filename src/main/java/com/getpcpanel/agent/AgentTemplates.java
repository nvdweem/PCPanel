package com.getpcpanel.agent;

import java.util.List;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.agent.AgentPlaces.Place;
import com.getpcpanel.template.TemplateReference;
import com.getpcpanel.template.rest.TemplateResource;
import com.getpcpanel.template.rest.dto.TemplatePartDto;
import com.getpcpanel.template.rest.dto.TemplatePreviewDto;
import com.getpcpanel.template.rest.dto.TemplatePreviewRequestDto;
import com.getpcpanel.template.rest.dto.TemplateProblemDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** What an agent can look up about templates and conditions, and a try of one that changes nothing. */
@ApplicationScoped
public class AgentTemplates {
    static final String FILE = "/agent/templates.md";
    private static final int MAX_VALUES = 150;
    private static final int MAX_NOW = 40;
    private static final String NOTHING = "nothing";

    /** What a template is for. */
    public enum Kind {
        text, condition
    }

    @Inject ObjectMapper mapper;
    @Inject TemplateReference reference;
    @Inject TemplateResource templates;
    @Inject AgentDoor door;

    /** How to write templates and which groups of values there are; with {@code about} the values it is about, and what there is of them now. */
    ObjectNode describe(@Nullable String about, @Nullable Place place, @Nullable String control) {
        var result = mapper.createObjectNode();
        if (StringUtils.isBlank(about)) {
            result.put("howToWrite", AgentGuidelines.text(FILE).strip());
            var groups = result.putArray("groups");
            reference.groups().forEach(g -> groups.addObject().put("name", g.name()).put("title", g.title()).put("about", g.about()));
            var functions = result.putArray("functions");
            reference.functions().forEach(f -> functions.addObject().put("write", f.write()).put("about", f.about()));
            return result.put("next", "Call this again with about: a group's name, or words such as 'microphone muted', for the values themselves");
        }
        var values = result.putArray("values");
        var found = reference.find(about);
        found.stream().limit(MAX_VALUES).forEach(v -> values.addObject().put("write", v.write()).put("gives", v.gives()).put("about", v.about()));
        if (found.size() > MAX_VALUES) {
            result.put("more", (found.size() - MAX_VALUES) + " more; use more words");
        }
        if (found.isEmpty()) {
            result.put("why", "No value is about this; without about you get the groups there are");
        }
        if (!door.readsValues()) {
            return result;
        }
        var now = result.putArray("now");
        templates.search(about, serial(place, control), index(place, control), slot(place, control, null), MAX_NOW)
                 .forEach(m -> now.addObject().put("write", m.insert()).put("is", StringUtils.defaultIfBlank(m.title() + " " + m.property(), null)).put("value", m.value()));
        return result;
    }

    /** What {@code template} gives now, with what its values are and its mistakes. */
    ObjectNode test(String template, Kind kind, @Nullable Place place, @Nullable String control, @Nullable Slot slot) {
        var condition = kind == Kind.condition;
        if (!door.readsValues()) {
            return mistakes(mapper.createObjectNode().put("gives", AgentDoor.NO_VALUES + ". Its mistakes are below"), templates.check(template, condition));
        }
        var request = new TemplatePreviewRequestDto(template, serial(place, control), index(place, control), condition ? "condition" : slot(place, control, slot), null, null, null, null, condition);
        var given = templates.preview(request);
        var result = mapper.createObjectNode();
        if (condition) {
            result.put("is", "on".equals(given.verdict()) ? "so now" : "blink".equals(given.verdict()) ? "blink" : "not so now");
        } else {
            result.put("gives", given.output());
        }
        parts(result.putArray("values"), condition ? given.parts() : templates.parts(request));
        return mistakes(result, given);
    }

    private static ObjectNode mistakes(ObjectNode result, TemplatePreviewDto given) {
        if (given.error() != null) {
            result.put("error", given.error());
        }
        if (!given.literalTags().isEmpty()) {
            var left = result.putArray("leftAsText");
            given.literalTags().forEach(left::add);
        }
        mistakes(result.putArray("mistakes"), given.problems());
        return result;
    }

    private static void parts(ArrayNode target, List<TemplatePartDto> parts) {
        parts.forEach(p -> target.addObject().put("value", p.expression()).put("now", StringUtils.defaultIfEmpty(p.value(), NOTHING)));
    }

    private static void mistakes(ArrayNode target, List<TemplateProblemDto> problems) {
        problems.forEach(p -> {
            var mistake = target.addObject().put("at", p.text()).put("mistake", p.message());
            if (p.fix() != null) {
                mistake.put("instead", p.fix());
            }
        });
    }

    @Nullable
    private static String serial(@Nullable Place place, @Nullable String control) {
        return place == null || StringUtils.isBlank(control) ? null : place.serial();
    }

    /** The logo has conditions but no index of its own. */
    private static int index(@Nullable Place place, @Nullable String control) {
        return place == null || StringUtils.isBlank(control) ? 0 : isLogo(place, control) ? -1 : place.control(control);
    }

    @Nullable
    private static String slot(@Nullable Place place, @Nullable String control, @Nullable Slot slot) {
        if (place == null || StringUtils.isBlank(control)) {
            return null;
        }
        return slot == null && !isLogo(place, control) && AgentChoices.showsText(place, place.control(control)) ? "display" : AgentChoices.slotName(slot);
    }

    private static boolean isLogo(Place place, String control) {
        return "logo".equals(control) && place.descriptor().layout() == null;
    }
}
