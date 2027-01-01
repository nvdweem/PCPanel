package com.getpcpanel.device.provider.midi.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MidiTemplateRegistryTest {
    @TempDir Path userDir;
    private MidiTemplateRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new MidiTemplateRegistry("midi-templates-test", userDir);
    }

    private static String template(String id, String name) {
        return MidiTemplateTest.MINIMAL.replace("\"test-device\"", "\"" + id + "\"").replace("\"Test device\"", "\"" + name + "\"");
    }

    @Test
    void anImportWithTheIdOfABuiltInIsKeptNextToIt() {
        var imported = registry.importUser(template("builtin", "Shared"), true);

        assertNotEquals("builtin", imported.id());
        assertEquals("Shared (copy)", imported.name());
        assertTrue(registry.info("builtin").orElseThrow().builtIn());
    }

    @Test
    void anImportOfATemplateYouHaveReplacesItOrIsKeptBoth() {
        registry.importUser(template("mine", "Mine"), false);

        var both = registry.importUser(template("mine", "Theirs"), false);
        var replaced = registry.importUser(template("mine", "Theirs"), true);

        assertNotEquals("mine", both.id());
        assertEquals("mine", replaced.id());
        assertEquals("Theirs", registry.find("mine").orElseThrow().name());
    }

    @Test
    void anImportWithANewIdKeepsIt() {
        assertEquals("fresh", registry.importUser(template("fresh", "Fresh"), false).id());
    }

    @Test
    void anOversizedOrBrokenImportIsRefused() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> registry.importUser("{" + " ".repeat(300 * 1024) + "}", false));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> registry.importUser("not json", false));
    }

    @Test
    void loadsBuiltInsFromIndex() {
        var found = registry.find("builtin");

        assertTrue(found.isPresent());
        assertEquals("Built-in device", found.get().name());
        assertTrue(registry.info("builtin").orElseThrow().builtIn());
    }

    @Test
    void oneThatComesWithTheAppWithoutMidiMessagesIsForTheScreen() {
        var shipped = new MidiTemplateRegistry("midi-templates", userDir);

        assertTrue(shipped.info("desk-mixer").orElseThrow().forScreen());
        assertFalse(shipped.info("behringer-x-touch-one-mc").orElseThrow().forScreen());
        var own = shipped.importUser(shipped.find("desk-mixer").orElseThrow().write(), false);
        assertFalse(shipped.info(own.id()).orElseThrow().forScreen(), "your own can still get messages");
    }

    @Test
    void userTemplateOverridesBuiltIn() throws Exception {
        Files.writeString(userDir.resolve("mine.json"), template("builtin", "My version"));
        registry.reload();

        assertEquals("My version", registry.find("builtin").orElseThrow().name());
        assertFalse(registry.info("builtin").orElseThrow().builtIn());
        assertEquals(3, registry.all().size(), "the user's version in place of the built-in, beside the other built-ins");
    }

    @Test
    void brokenUserFileDoesNotStopOthers() throws Exception {
        Files.writeString(userDir.resolve("broken.json"), "{ not json");
        Files.writeString(userDir.resolve("invalid.json"), template("", "No id"));
        Files.writeString(userDir.resolve("good.json"), template("good", "Good"));
        registry.reload();

        assertTrue(registry.find("good").isPresent());
        assertTrue(registry.find("builtin").isPresent());
        assertEquals(4, registry.all().size(), "three built-ins and the good user template");
    }

    @Test
    void suggestionsMatchPortName() {
        assertEquals("builtin", registry.suggestionsFor("X-TOUCH ONE").getFirst().id());
        assertTrue(registry.suggestionsFor("nanoKONTROL2").isEmpty());
    }

    @Test
    void saveUserWritesAndRejectsInvalid() {
        registry.saveUser(MidiTemplate.read(template("saved", "Saved")));

        assertTrue(Files.exists(userDir.resolve("saved.json")));
        assertTrue(registry.find("saved").isPresent());
        assertThrows(IllegalArgumentException.class, () -> registry.saveUser(MidiTemplate.read(template("", "No id"))));
    }

    @Test
    void saveUserRejectsUnsafeIds() {
        assertThrows(IllegalArgumentException.class, () -> registry.saveUser(MidiTemplate.read(template("../evil", "Evil"))));
    }

    @Test
    void deleteUserRemovesFile() {
        registry.saveUser(MidiTemplate.read(template("gone", "Gone")));
        registry.deleteUser("gone");

        assertFalse(Files.exists(userDir.resolve("gone.json")));
        assertTrue(registry.find("gone").isEmpty());
    }
}
