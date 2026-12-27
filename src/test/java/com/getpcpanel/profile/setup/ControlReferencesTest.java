package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.meta.ControlReference;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ControlReferencesTest {
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    @SuppressWarnings("unchecked")
    static List<Class<? extends Command>> commandTypes() {
        var types = new ArrayList<Class<? extends Command>>();
        for (var c : AppLikeMapper.scanProjectClasses()) {
            if (Command.class.isAssignableFrom(c) && !Modifier.isAbstract(c.getModifiers()) && !c.isInterface()) {
                types.add((Class<? extends Command>) c);
            }
        }
        return types;
    }

    private final ControlReferences refs = new ControlReferences(commandTypes());

    @Test
    void controlReferencesBecomeIdsAndThisControlStays() throws Exception {
        var tree = JSON.readTree("""
                {"dial":[{"_type":"volume.choose-app","control":2},{"_type":"discord.select-user","control":-1}]}""");

        refs.toIds(tree, Map.of(2, "fader")::get);

        assertEquals("fader", tree.at("/dial/0/control").asString(""));
        assertEquals(-1, tree.at("/dial/1/control").asInt(0));
    }

    @Test
    void idsBecomeThisInstallsIndices() throws Exception {
        var tree = JSON.readTree("""
                {"dial":[{"_type":"volume.choose-app","control":"fader"}]}""");

        var unresolved = refs.toIndices(tree, Map.of("fader", 7)::get);

        assertEquals(7, tree.at("/dial/0/control").asInt(0));
        assertTrue(unresolved.isEmpty());
    }

    @Test
    void anActionNamingAControlTheDeviceLacksIsDropped() throws Exception {
        var tree = JSON.readTree("""
                {"dial":[{"_type":"volume.choose-app","control":"wheel"},{"_type":"keyboard.media","button":"playPause"}]}""");

        var unresolved = refs.toIndices(tree, Map.<String, Integer>of()::get);

        assertEquals(List.of("wheel"), unresolved);
        assertEquals(1, tree.at("/dial").size());
        assertEquals("keyboard.media", tree.at("/dial/0/_type").asString(""));
    }

    /** A field holding another control's index must be translated, or a shared setup points at the wrong control. */
    @Test
    void everyControlFieldIsMarked() {
        var unmarked = new ArrayList<String>();
        for (var type : commandTypes()) {
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                for (var field : c.getDeclaredFields()) {
                    var isIndex = field.getType() == int.class || field.getType() == Integer.class;
                    if (isIndex && field.getName().toLowerCase().contains("control") && !field.isAnnotationPresent(ControlReference.class)) {
                        unmarked.add(type.getSimpleName() + "." + field.getName());
                    }
                }
            }
        }
        assertEquals(List.of(), unmarked);
    }
}
