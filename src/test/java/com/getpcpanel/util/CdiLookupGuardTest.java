package com.getpcpanel.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * A bean the app reaches only through {@link CdiHelper} is removed by Arc at build time as unused, so the lookup fails in
 * every packaged build while tests and dev mode still find it. Each such bean must be {@code @Unremovable}, observe an
 * event, or be injected somewhere.
 */
class CdiLookupGuardTest {
    private static final Pattern LOOKUP = Pattern.compile("CdiHelper\\.\\w+\\((\\w+)\\.class");
    private static final Pattern SCOPED_CLASS = Pattern.compile("@(ApplicationScoped|Singleton|Dependent|RequestScoped)\\b[\\s\\S]*?\\bclass\\s+(\\w+)");

    @Test
    void everyBeanLookedUpByClassSurvivesTheBuild() throws IOException {
        Map<String, String> sources = new HashMap<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                sources.put(file.getFileName().toString().replace(".java", ""), Files.readString(file));
            }
        }
        var lookedUp = new TreeSet<String>();
        sources.values().forEach(text -> LOOKUP.matcher(text).results().forEach(m -> lookedUp.add(m.group(1))));
        var removed = new TreeSet<String>();
        for (var name : lookedUp) {
            var text = sources.get(name);
            if (text == null || !SCOPED_CLASS.matcher(text).find() || text.contains("@Unremovable") || text.contains("@Observes")) {
                continue;
            }
            var injected = Pattern.compile("(@Inject[^;{]*\\b" + name + "\\b)|(\\(\\s*[^)]*\\b" + name + "\\s+\\w+[^)]*\\)\\s*\\{)|(Instance<" + name + ">)|(final " + name + " \\w+;)");
            var used = sources.entrySet().stream().anyMatch(e -> !e.getKey().equals(name) && injected.matcher(e.getValue()).find());
            if (!used) {
                removed.add(name);
            }
        }
        assertEquals(List.of(), List.copyOf(removed), "reached only through CdiHelper: mark @Unremovable");
    }
}
