package com.getpcpanel.integration.program;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.template.TemplateSegment;
import com.getpcpanel.util.LocalPaths;

import one.util.streamex.StreamEx;

/**
 * Tells whether cmd.exe reads part of a command line a second time, when the quoting and escaping of the first time are
 * gone: a batch file puts its arguments into its own lines ({@code %1}), another {@code cmd} gets them as a new command
 * line, and so does cmd.exe itself behind {@code call}, and for a command of its own in a pipe or behind {@code start}.
 * In doubt the answer is yes.
 */
final class SecondReading {
    private static final Pattern BATCH_NAME = Pattern.compile("(?i)\\.(bat|cmd)(?![a-z0-9_])");
    private static final Pattern PIPE = Pattern.compile("(?<!\\|)\\|(?!\\|)");
    private static final Pattern VARIABLE = Pattern.compile("%([^%:]+)%");
    private static final String SEPARATORS = " \t\r\n\f&|<>()@,;=";
    /** The commands cmd.exe carries out itself. */
    private static final Set<String> BUILT_IN = Set.of("assoc", "break", "call", "cd", "chdir", "cls", "color", "copy", "date", "del", "dir", "dpath",
            "echo", "endlocal", "erase", "exit", "for", "ftype", "goto", "if", "md", "mkdir", "mklink", "move", "path", "pause", "popd", "prompt", "pushd",
            "rd", "rem", "ren", "rename", "rmdir", "set", "setlocal", "shift", "start", "time", "title", "type", "ver", "verify", "vol");

    /** @param own any of it is the user's text */
    private record Word(String text, boolean own) {
    }

    private final UnaryOperator<String> environment;
    private final File directory;

    /** @param directory where the command line runs */
    SecondReading(UnaryOperator<String> environment, File directory) {
        this.environment = environment;
        this.directory = directory;
    }

    static SecondReading ofThisProcess() {
        return new SecondReading(System::getenv, new File("").getAbsoluteFile());
    }

    boolean happensIn(List<TemplateSegment> line) {
        var segments = StreamEx.of(line).map(s -> s.literal() ? TemplateSegment.literal(expand(s.text())) : s).toList();
        if (BATCH_NAME.matcher(CommandLine.text(segments).replace("^", "").replace("\"", "")).find()) {
            return true;
        }
        var own = StreamEx.of(segments).filter(TemplateSegment::literal).map(TemplateSegment::text).joining(" ");
        var named = words(segments);
        // A network path is not looked at: that signs Windows in to its host, which a value may have named.
        if (StreamEx.of(named).anyMatch(word -> word.own() && LocalPaths.isRemote(word.text()))) {
            return true;
        }
        var words = StreamEx.of(named).map(Word::text).remove(LocalPaths::isRemote).toList();
        var names = StreamEx.of(words).map(word -> StringUtils.substringAfterLast("\\" + word.replace('/', '\\'), "\\").toLowerCase(Locale.ROOT)).toSet();
        if (names.contains("cmd") || names.contains("cmd.exe") || names.contains("call")) {
            return true;
        }
        if ((names.contains("start") || PIPE.matcher(own).find()) && (own.contains("(") || StreamEx.of(words).without("start").anyMatch(SecondReading::isBuiltIn))) {
            return true;
        }
        return isBatchFile(words);
    }

    private String expand(String text) {
        return VARIABLE.matcher(text).replaceAll(m -> Matcher.quoteReplacement(Objects.requireNonNullElse(environment.apply(m.group(1)), m.group())));
    }

    /** Also as {@code echo.} or {@code cd\}. */
    private static boolean isBuiltIn(String word) {
        var end = StringUtils.indexOfAny(word, ".:/\\[]+");
        return BUILT_IN.contains((end < 0 ? word : word.substring(0, end)).toLowerCase(Locale.ROOT));
    }

    /**
     * Whether one of the words, without an extension, names a batch file: by its path, or in a folder cmd.exe looks in. The
     * folders named in the line count too, as in {@code cd C:\scripts && backup}.
     */
    private boolean isBatchFile(List<String> words) {
        var folders = StreamEx.of(directory)
                              .append(StreamEx.of(words).map(this::file).filter(File::isDirectory))
                              .append(StreamEx.split(StringUtils.defaultString(environment.apply("PATH")), ';').map(dir -> dir.replace("\"", "").strip())
                                              .remove(String::isEmpty).map(File::new))
                              .toList();
        return StreamEx.of(words).flatMap(word -> StreamEx.of(word, StringUtils.substringBefore(word, "/"))) // a switch can stand right behind the name
                       .remove(String::isEmpty).distinct()
                       .anyMatch(word -> new File(word).isAbsolute() ? runsBatch(new File(word)) : StreamEx.of(folders).anyMatch(dir -> runsBatch(new File(dir, word))));
    }

    private File file(String word) {
        var file = new File(word);
        return file.isAbsolute() ? file : new File(directory, word);
    }

    /** Whether the first file PATHEXT finds for this name is a batch file. */
    private boolean runsBatch(File name) {
        var extensions = StringUtils.defaultIfBlank(environment.apply("PATHEXT"), ".COM;.EXE;.BAT;.CMD");
        return StreamEx.split(extensions, ';').map(String::strip).remove(String::isEmpty)
                       .findFirst(extension -> new File(name.getPath() + extension).isFile())
                       .filter(extension -> BATCH_NAME.matcher(extension).matches()).isPresent();
    }

    /** The line's words as cmd.exe splits them, quotes and carets removed. What a template gave never splits one. */
    private static List<Word> words(List<TemplateSegment> segments) {
        var words = new ArrayList<Word>();
        var word = new StringBuilder();
        var own = false;
        var quoted = false;
        for (var segment : segments) {
            if (!segment.literal()) {
                word.append(segment.text());
                continue;
            }
            for (var c : segment.text().toCharArray()) {
                if (c == '"') {
                    quoted = !quoted;
                } else if (!quoted && SEPARATORS.indexOf(c) >= 0) {
                    words.add(new Word(word.toString(), own));
                    word.setLength(0);
                    own = false;
                } else if (quoted || c != '^') {
                    word.append(c);
                    own = true;
                }
            }
        }
        words.add(new Word(word.toString(), own));
        words.removeIf(w -> w.text().isEmpty());
        return words;
    }
}
