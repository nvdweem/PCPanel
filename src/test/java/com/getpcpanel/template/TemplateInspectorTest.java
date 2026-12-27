package com.getpcpanel.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.getpcpanel.template.rest.dto.TemplateMatchDto;
import com.getpcpanel.template.rest.dto.TemplateProblemDto;

import io.quarkus.qute.ReflectionValueResolver;
import io.quarkus.qute.TemplateData;

class TemplateInspectorTest {
    @TemplateData
    @TemplateDoc("Home things")
    public static final class Root {
        @TemplateDoc("Lamps, by id")
        public LazyMap<Lamp> getLamp() {
            var lamps = new LinkedHashMap<String, Lamp>();
            lamps.put("light.kitchen", new Lamp("Kitchen lamp", 80L, true));
            lamps.put("desk", new Lamp("Desk lamp", null, false));
            return LazyMap.of(lamps, lamps::get);
        }

        public boolean isStreaming() {
            return true;
        }

        @javax.annotation.Nullable
        public Lamp getDefaultInput() {
            return null;
        }
    }

    @TemplateData
    public record Lamp(@TemplateDoc("Name") String name, @TemplateDoc("Level, 0–100") Long level, @TemplateDoc("On") boolean on) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static final TemplateScope SCOPE = TemplateScope.EMPTY.withValue(42L).withName(() -> "Spotify");
    private final TemplateService service = service();
    private final TemplateInspector inspector = new TemplateInspector();
    private final TemplateSearch search = new TemplateSearch();

    {
        inspector.templates = service;
        search.templates = service;
    }

    private static TemplateService service() {
        var service = new TemplateService();
        var builder = io.quarkus.qute.Engine.builder().addDefaults().addValueResolver(new ReflectionValueResolver()).strictRendering(false);
        TemplateFunctions.resolvers().forEach(builder::addValueResolver);
        builder.addResultMapper(new ListText());
        TemplateFunctions.namespaceResolvers().forEach(builder::addNamespaceResolver);
        service.engine = builder.build();
        service.core = new CoreTemplateVariables() {
            @Override
            Object get(String name, TemplateScope scope) {
                return Map.<String, Object>of("percent", 64L, "name", "Spotify", "value", 42L).get(name);
            }
        };
        service.namespaces = List.of(new TemplateNamespace() {
            @Override
            public String name() {
                return "home";
            }

            @Override
            public Class<?> rootType() {
                return Root.class;
            }

            @Override
            public Object root(TemplateScope scope) {
                return new Root();
            }
        });
        service.init();
        return service;
    }

    private TemplateProblemDto only(List<TemplateProblemDto> problems) {
        assertEquals(1, problems.size(), problems.toString());
        return problems.getFirst();
    }

    @Test
    void aMistypedNameComesWithTheOneThatWasMeant() {
        var source = "{{ name }}\n{{ percnt }}%";
        var p = only(inspector.problems(source, SCOPE, true));
        assertEquals("unknown", p.kind());
        assertEquals("percnt", source.substring(p.start(), p.end()));
        assertEquals("percnt doesn't exist.", p.message());
        assertEquals("percent", p.fix());
        assertEquals("Change to percent", p.fixLabel());
    }

    @Test
    void aMistypedPropertyIsComparedWithThoseOfItsKindAlsoWithoutAValue() {
        assertEquals("level", only(inspector.conditionProblems("home.lamp.desk.levl > 10", SCOPE)).fix());
        assertEquals("on", only(inspector.conditionProblems("home.defaultInput.onn", SCOPE)).fix());
        assertEquals("round", only(inspector.problems("{{ percent.rond(0) }}", SCOPE, false)).fix());
        assertNull(only(inspector.conditionProblems("home.zzzzzz", SCOPE)).fix());
    }

    @ParameterizedTest
    @ValueSource(strings = { "home.streaming && !home.lamp.desk.on", "(percent > 10 || percent < 5) && name == 'x (y'", "home.lamp.get('light.kitchen').level >= 80",
            "{{ home.streaming }}", "percent.round(0) == 64", "math:max(percent, 3) > 4", "name != 'a.b' and home.streaming" })
    void goodConditionsHaveNoProblems(String condition) {
        assertEquals(List.of(), inspector.conditionProblems(condition, SCOPE));
    }

    @ParameterizedTest
    @ValueSource(strings = { "home.streaming && ", "|| home.streaming", "(home.streaming", "name == 'x", "home.streaming)" })
    void somethingLeftOpenOrOutIsSaid(String condition) {
        assertEquals("syntax", only(inspector.conditionProblems(condition, SCOPE)).kind());
    }

    @Test
    void textsOfOtherProgramsAreLeftAlone() {
        assertEquals(List.of(), inspector.problems("{{ states('sensor.x') }} {{ thing | upper }} {\"a\": 1}", SCOPE, false));
        assertEquals(List.of(), inspector.problems("{{#for l in home.lamp}}{{ l.anything }}{{/for}}", SCOPE, false));
    }

    @Test
    void whatIsLeftOpenInATextIsSaid() {
        assertEquals("{{ percent }}", only(inspector.problems("{{ percent", SCOPE, true)).fix());
        assertEquals("{{#if}} isn't closed.", only(inspector.problems("{{#if home.streaming}}x", SCOPE, true)).message());
    }

    @Test
    void aValueTypedAsAWordIsOnlySaidWherePeopleReadTheText() {
        var p = only(inspector.problems("{{ name }}\nVolume percent", SCOPE, true));
        assertEquals("word", p.kind());
        assertEquals("Use 64", p.fixLabel());
        assertEquals("{{ percent }}", p.fix());
        assertEquals(List.of(), inspector.problems("Volume percent", SCOPE, false));
        assertEquals(List.of(), inspector.problems("muted", SCOPE, true), "without a value now it is just a word");
    }

    @Test
    void partsNameWhatAConditionGoesBy() {
        var parts = inspector.parts("home.streaming && home.lamp.get('light.kitchen').level > 80 && percent < 5", SCOPE);
        assertEquals(List.of("Streaming", "Kitchen lamp level", "This control level"), parts.stream().map(p -> p.label()).toList());
        assertEquals(List.of("true", "80", "64"), parts.stream().map(p -> p.value()).toList());
        assertEquals("Default microphone on", inspector.parts("home.defaultInput.on", SCOPE).getFirst().label());
    }

    @Test
    void searchFindsValuesAnywhere() {
        var found = search.search("kitch", SCOPE, 10);
        assertEquals(List.of("level", "name", "on"), found.stream().map(TemplateMatchDto::property).sorted().toList());
        var level = found.stream().filter(f -> f.property().equals("level")).findFirst().orElseThrow();
        assertEquals("Kitchen lamp", level.title());
        assertEquals("home.lamp.get('light.kitchen').level", level.insert());
        assertEquals("80", level.value());
        assertEquals("percent", search.search("percent", SCOPE, 10).getFirst().insert());
        assertEquals(List.of(), search.search(" ", SCOPE, 10));
        assertTrue(search.search("lamp desk", SCOPE, 10).stream().allMatch(f -> f.title().equals("Desk lamp")));
    }
}
