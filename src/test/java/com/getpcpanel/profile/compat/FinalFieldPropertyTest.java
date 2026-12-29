package com.getpcpanel.profile.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.StubBeans;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.profile.Save;

import one.util.streamex.IntStreamEx;
import one.util.streamex.StreamEx;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.introspect.BeanPropertyDefinition;

/**
 * Loading a save never writes a final field. Jackson does that for a property it finds no constructor parameter or setter
 * for, typically because the {@code @JsonCreator} parameter has another name than the getter writes. That relies on
 * reflection being allowed to change the field, and one refused write makes the whole {@code profiles.json} unreadable.
 */
@DisplayName("Loading a save never writes a final field")
@ResourceLock("cdi")
class FinalFieldPropertyTest {
    private static final List<Class<?>> PROJECT_CLASSES = AppLikeMapper.scanProjectClasses();

    private final ObjectMapper mapper = AppLikeMapper.build(PROJECT_CLASSES);
    /** Leaves out what could only be set through a final field, so such a value is lost. */
    private final ObjectMapper withoutFinalFields = mapper.rebuild().disable(MapperFeature.ALLOW_FINAL_FIELDS_AS_MUTATORS).build();

    @BeforeAll
    static void stubContainer() {
        StubBeans.install();
    }

    @Test
    @DisplayName("no property of a type in a save is set through a final field")
    void noPropertyNeedsAFinalField() {
        var found = new TreeSet<String>();
        var types = typesInASave();
        assertTrue(types.containsAll(SaveFixtureGenerator.concreteCommands()), "sanity: every command is looked at");
        for (var type : types) {
            for (var property : propertiesReadInto(type)) {
                if (!property.hasConstructorParameter() && !property.hasSetter() && property.hasField()
                        && Modifier.isFinal(property.getField().getModifiers())) {
                    found.add(type.getName() + "#" + property.getName());
                }
            }
        }
        assertTrue(found.isEmpty(), () -> "Jackson sets these properties by writing a final field, and where that is refused a save "
                + "that holds one cannot be read. Name the @JsonCreator parameter as the property is written, and keep a name "
                + "older saves use as its @JsonAlias: " + found);
    }

    /**
     * Jackson sets a field through a method handle, which carries these types as an {@code int}. The native image Liberica
     * NIK 25.0.4 makes (the Intel Mac build) refuses that for a field, though not for a setter or constructor.
     */
    @Test
    @DisplayName("no boolean, byte, short or char is set through its field")
    void noSmallPrimitiveIsSetThroughItsField() {
        var small = Set.of(boolean.class, byte.class, short.class, char.class);
        var found = new TreeSet<String>();
        var types = typesInASave();
        StreamEx.of(PROJECT_CLASSES).filter(c -> c.getName().contains(".dto.") && !c.isInterface() && !c.isEnum()).forEach(types::add);
        for (var type : types) {
            for (var property : propertiesReadInto(type)) {
                if (!property.hasConstructorParameter() && !property.hasSetter() && property.hasField() && small.contains(property.getField().getRawType())) {
                    found.add(type.getName() + "#" + property.getName());
                }
            }
        }
        assertTrue(found.isEmpty(), () -> "Give these properties a setter, or no save that holds one can be read on an Intel Mac: " + found);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = { "profiles-1.7.1.json", "profiles-1.8.json", "profiles-2.0.json", "profiles-2.1.json" })
    @DisplayName("an older save keeps every value without final fields")
    void olderSavesKeepEveryValue(String fixture) throws IOException {
        String json;
        try (var in = FinalFieldPropertyTest.class.getResourceAsStream("/legacy-saves/" + fixture)) {
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        var expected = mapper.valueToTree(mapper.readValue(json, Save.class));

        assertEquals(List.of(), differences("", expected, mapper.valueToTree(withoutFinalFields.readValue(json, Save.class))));
        assertEquals(List.of(), differences("", expected, mapper.valueToTree(withoutFinalFields.readValue(mapper.writeValueAsString(expected), Save.class))));
    }

    @Test
    @DisplayName("every command keeps every value without final fields")
    void commandsKeepEveryValue() {
        for (var type : SaveFixtureGenerator.concreteCommands()) {
            var json = mapper.writeValueAsString(new SavePopulator(Set.of()).construct(type, 0));

            var read = withoutFinalFields.readValue(json, Command.class);

            assertEquals(List.of(), differences("", mapper.readTree(json), mapper.readTree(mapper.writeValueAsString(read))), type.getName());
        }
    }

    /** Where two documents differ, as a whole save is too long to read in a failure. */
    private static List<String> differences(String path, JsonNode expected, JsonNode actual) {
        if (expected.isObject() && actual.isObject()) {
            var names = new TreeSet<>(expected.propertyNames());
            names.addAll(actual.propertyNames());
            return StreamEx.of(names).flatCollection(n -> differences(path + "/" + n, expected.path(n), actual.path(n))).toList();
        }
        if (expected.isArray() && actual.isArray() && expected.size() == actual.size()) {
            return IntStreamEx.range(expected.size()).boxed().flatCollection(i -> differences(path + "/" + i, expected.get(i), actual.get(i))).toList();
        }
        return expected.equals(actual) ? List.of() : List.of(path + ": " + expected + " became " + actual);
    }

    /** The properties Jackson sets: of the type's builder when it is read through one, which has setters of its own. */
    private List<BeanPropertyDefinition> propertiesReadInto(Class<?> type) {
        var config = mapper.deserializationConfig();
        var introspector = config.classIntrospectorInstance();
        var javaType = mapper.constructType(type);
        var builder = config.getAnnotationIntrospector().findPOJOBuilder(config, introspector.introspectClassAnnotations(javaType));
        var description = AppLikeMapper.deserialized(mapper, type);
        return builder == null ? description.findProperties()
                : introspector.introspectForDeserializationWithBuilder(mapper.constructType(builder), description).findProperties();
    }

    /** Every concrete project type Jackson can make while it reads a {@link Save}. */
    private Set<Class<?>> typesInASave() {
        var result = new HashSet<Class<?>>();
        var seen = new HashSet<Class<?>>();
        var queue = new ArrayDeque<JavaType>(List.of(mapper.constructType(Save.class), mapper.constructType(Command.class)));
        while (!queue.isEmpty()) {
            var type = queue.poll();
            if (type.getContentType() != null) {
                queue.add(type.getContentType());
            }
            var raw = type.getRawClass();
            if (!raw.getName().startsWith("com.getpcpanel.") || raw.isEnum() || !seen.add(raw)) {
                continue;
            }
            PROJECT_CLASSES.stream().filter(c -> c != raw && raw.isAssignableFrom(c)).map(mapper::constructType).forEach(queue::add);
            if (raw.isInterface() || Modifier.isAbstract(raw.getModifiers())) {
                continue;
            }
            result.add(raw);
            for (var property : propertiesReadInto(raw)) {
                queue.add(property.getPrimaryType());
            }
        }
        return result;
    }
}
