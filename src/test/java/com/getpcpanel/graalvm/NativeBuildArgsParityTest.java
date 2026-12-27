package com.getpcpanel.graalvm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The GraalVM native-image build args live in TWO places that must stay identical: the
 * {@code quarkus.native.additional-build-args} property in {@code pom.xml} (used when
 * {@code quarkus:dev}/{@code quarkus:build} is invoked directly) and the copy in
 * {@code application.properties} (authoritative during a full {@code mvn package}/CI). They are
 * hand-maintained, so this test fails the build the moment they drift, rather than silently
 * producing different native images locally vs. in CI (see CLAUDE.md, GraalVM native-image section).
 *
 * <p>The per-OS {@code ${native.platform.linker.args}} placeholder is an identical Maven reference in both
 * files, so it is stripped before comparison.
 */
@DisplayName("Native-image additional-build-args parity (pom.xml vs application.properties)")
class NativeBuildArgsParityTest {
    private static final String KEY = "quarkus.native.additional-build-args";
    private static final String NATIVE_IMAGE_PROPERTIES =
            "src/main/resources/META-INF/native-image/com.getpcpanel/pcpanel/native-image.properties";
    private static final Pattern POM_ELEMENT =
            Pattern.compile("<" + Pattern.quote(KEY) + ">(.*?)</" + Pattern.quote(KEY) + ">", Pattern.DOTALL);

    @Test
    @DisplayName("pom.xml and application.properties declare the same set of build args")
    void argsAreInSync() {
        var root = projectRoot();
        var pomArgs = parse(extractFromPom(root.resolve("pom.xml")));
        var propArgs = parse(extractFromProperties(root.resolve("src/main/resources/application.properties")));

        // Guard against an extraction bug silently comparing two empty sets.
        assertTrue(pomArgs.contains("-J-XX:-UseCompressedOops"), "Args not parsed from pom.xml: " + pomArgs);

        var onlyInPom = new TreeSet<>(pomArgs);
        onlyInPom.removeAll(propArgs);
        var onlyInProps = new TreeSet<>(propArgs);
        onlyInProps.removeAll(pomArgs);

        assertEquals(propArgs, pomArgs,
                "quarkus.native.additional-build-args drifted between pom.xml and application.properties.\n"
                        + "  Only in pom.xml: " + onlyInPom + "\n"
                        + "  Only in application.properties: " + onlyInProps + "\n"
                        + "Keep both copies identical (see CLAUDE.md, GraalVM native-image section).");
    }

    @Test
    @DisplayName("the run-time initialized classes are not on the command line, which cmd.exe limits to 8191 characters")
    void runTimeInitializationStaysOffTheCommandLine() {
        var root = projectRoot();
        var args = parse(extractFromProperties(root.resolve("src/main/resources/application.properties")));

        assertTrue(args.stream().noneMatch(arg -> arg.startsWith("--initialize-at-run-time")),
                "List run-time initialized classes in " + NATIVE_IMAGE_PROPERTIES + " instead: " + args);
        assertTrue(read(root.resolve(NATIVE_IMAGE_PROPERTIES)).contains("--initialize-at-run-time=com.sun.jna"),
                NATIVE_IMAGE_PROPERTIES + " lists the run-time initialized classes");
    }

    @Test
    @DisplayName("** is a whole path segment in every resource pattern, as native-image takes it for nothing else")
    void resourcePatternsMatchWholeSegments() {
        var root = projectRoot();
        var pom = read(root.resolve("pom.xml"));
        var patterns = Pattern.compile("<(native\\.platform\\.resources|quarkus\\.native\\.resources\\.includes)>(.*?)</").matcher(pom).results()
                              .flatMap(match -> Arrays.stream(match.group(2).split(",")))
                              .toList();

        assertTrue(patterns.contains("**/win32-x86-64/*"), "Patterns not parsed from pom.xml: " + patterns);
        assertEquals(List.of(), patterns.stream()
                                        .filter(pattern -> Arrays.stream(pattern.split("/")).anyMatch(part -> part.contains("**") && !"**".equals(part)))
                                        .toList());
    }

    private static Set<String> parse(String raw) {
        var withoutPlaceholders = raw.replace("${native.platform.linker.args}", "");
        return Arrays.stream(withoutPlaceholders.split(","))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static String extractFromPom(Path pom) {
        var matcher = POM_ELEMENT.matcher(read(pom));
        assertTrue(matcher.find(), "Could not find <" + KEY + "> element in " + pom);
        return matcher.group(1);
    }

    private static String extractFromProperties(Path propsFile) {
        var props = new Properties();
        try (var in = Files.newInputStream(propsFile)) {
            props.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        var value = props.getProperty(KEY);
        assertNotNull(value, "Could not find " + KEY + " in " + propsFile);
        return value;
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path projectRoot() {
        var start = Path.of("").toAbsolutePath();
        for (var dir = start; dir != null; dir = dir.getParent()) {
            if (Files.exists(dir.resolve("pom.xml"))
                    && Files.exists(dir.resolve("src/main/resources/application.properties"))) {
                return dir;
            }
        }
        throw new IllegalStateException("Could not locate project root from " + start);
    }
}
