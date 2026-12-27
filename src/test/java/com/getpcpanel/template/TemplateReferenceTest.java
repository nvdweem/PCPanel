package com.getpcpanel.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.getpcpanel.AppLikeMapper;

import jakarta.inject.Inject;

/** Runs on every real namespace, none of which is connected to anything here. */
class TemplateReferenceTest {
    private final TemplateService service = new TemplateService();
    private final TemplateReference reference = new TemplateReference();
    private final TemplateInspector inspector = new TemplateInspector();

    @BeforeAll
    void setUp() throws Exception {
        var namespaces = new ArrayList<TemplateNamespace>();
        for (var type : AppLikeMapper.scanProjectClasses()) {
            if (TemplateNamespace.class.isAssignableFrom(type) && !type.isInterface() && !java.lang.reflect.Modifier.isAbstract(type.getModifiers())) {
                var constructor = type.getDeclaredConstructor();
                constructor.setAccessible(true);
                namespaces.add((TemplateNamespace) constructor.newInstance());
            }
        }
        for (var namespace : namespaces) {
            for (var field : namespace.getClass().getDeclaredFields()) {
                if (field.isAnnotationPresent(Inject.class)) {
                    field.setAccessible(true);
                    field.set(namespace, mock(field.getType()));
                }
            }
        }
        service.engine = TemplateRendererTest.engine();
        service.core = new CoreTemplateVariables();
        service.namespaces = namespaces;
        service.init();
        reference.templates = service;
        inspector.templates = service;
    }

    private List<String> written(String query) {
        return reference.find(query).stream().map(TemplateReference.Value::write).toList();
    }

    @Test
    void tellsTheValuesOfAnIntegrationThatIsNotConnected() {
        var discord = written("discord");
        assertTrue(discord.containsAll(List.of("discord.selfMuted", "discord.someoneSpeaking", "discord.speakers", "discord.user", "discord.user.get('<key>').speaking", "discord.selected.name")), discord.toString());
        var member = reference.find("discord user speaking").getFirst();
        assertEquals("true or false", member.gives());
        assertTrue(member.about().contains("talking"), member.about());
        assertTrue(written("home assistant entity").stream().anyMatch(v -> v.startsWith("ha.")));
    }

    @Test
    void findsByAnyWordsWhenNothingHasThemAll() {
        assertTrue(written("focused app name").contains("focusApp.name"));
        assertTrue(written("discord zzz").contains("discord.selfMuted"));
        assertEquals(List.of(), written("zzz"));
        assertEquals(List.of(), written(" "));
    }

    @Test
    void everyValueItNamesCanBeWritten() {
        for (var group : reference.groups()) {
            assertFalse(group.about().isBlank(), group.name());
            for (var value : reference.find(group.name())) {
                assertEquals(List.of(), inspector.problems("{{ " + value.write() + " }}", TemplateScope.EMPTY, false), value.write());
                assertFalse(value.about().isBlank(), value.write());
            }
        }
    }

    @Test
    void theExamplesAgentsGetAreRight() throws Exception {
        String text;
        try (var in = getClass().getResourceAsStream("/agent/templates.md")) {
            text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        var examples = Pattern.compile("`([^`]*\\{\\{ ?[^.][^`]*)`").matcher(text).results().map(r -> r.group(1)).filter(e -> !List.of("{{ }}", "{{ ... }}").contains(e)).toList();
        assertTrue(examples.size() >= 8, examples.toString());
        for (var example : examples) {
            assertEquals(List.of(), inspector.problems(example, TemplateScope.EMPTY, false), example);
            var result = service.preview(example, TemplateScope.EMPTY);
            assertEquals(List.of(), result.literalTags(), example);
            assertEquals(null, result.error(), example);
        }
        for (var condition : List.of("audio.defaultInput.muted", "percent > 50 && !muted")) {
            assertTrue(text.contains('`' + condition + '`'), condition);
            assertEquals(List.of(), inspector.conditionProblems(condition, TemplateScope.EMPTY), condition);
        }
    }
}
