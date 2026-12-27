package com.getpcpanel.template;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.template.rest.dto.TemplatePartDto;
import com.getpcpanel.template.rest.dto.TemplateProblemDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Says what is wrong with a template or condition and which values a condition goes by, for the editor. */
@ApplicationScoped
public class TemplateInspector {
    private static final Pattern TAG = Pattern.compile("\\{\\{(.*?)}}", Pattern.DOTALL);
    private static final Pattern SECTION = Pattern.compile("^\\s*([#/])\\s*([A-Za-z]+)(?:\\s+if\\b)?", Pattern.DOTALL);
    private static final Pattern ALIAS = Pattern.compile("^\\s*([A-Za-z_]\\w*)\\s+in\\b");
    private static final Pattern LET = Pattern.compile("([A-Za-z_]\\w*)\\s*=(?!=)");
    private static final Pattern LONE_PIPE = Pattern.compile("(?<!\\|)\\|(?!\\|)");
    private static final Set<String> RESERVED = Set.of("true", "false", "null", "and", "or", "not", "eq", "ne", "is", "gt", "ge", "lt", "le", "mod", "plus", "minus", "ifTruthy");
    private static final Set<String> ON_ANYTHING = Set.of("or", "ifTruthy", "get", "containsKey", "eq", "ne", "is", "gt", "ge", "lt", "le", "plus", "minus", "mod");
    /** Core values that are also ordinary words in a text on a display. */
    private static final List<String> ALSO_WORDS = List.of("percent", "muted");

    @Inject
    TemplateService templates;

    /** One name in the source: {@code audio.app.get('x').muted}, each segment with where it stands. */
    private record Segment(String text, int start, boolean call) {
        String name() {
            return call ? text.substring(0, text.indexOf('(')) : text;
        }
    }

    /** The mistakes in a text; {@code words}: also values typed as plain words, for a text people read. */
    public List<TemplateProblemDto> problems(String source, TemplateScope scope, boolean words) {
        var problems = new ArrayList<TemplateProblemDto>();
        var aliases = new HashSet<String>();
        var open = new ArrayDeque<int[]>();
        var names = new ArrayDeque<String>();
        var m = TAG.matcher(source);
        var last = 0;
        while (m.find()) {
            if (words) {
                words(source, last, m.start(), scope, problems);
            }
            last = m.end();
            var inner = m.group(1);
            var section = SECTION.matcher(inner);
            var from = m.start(1);
            if (section.find()) {
                var kind = section.group(2);
                from += section.end();
                if ("/".equals(section.group(1))) {
                    if (kind.equals(names.peek())) {
                        names.pop();
                        open.pop();
                    }
                    continue;
                }
                if (!"else".equals(kind)) {
                    names.push(kind);
                    open.push(new int[] { m.start(), m.end() });
                }
                var rest = source.substring(from, m.end(1));
                if ("for".equals(kind)) {
                    var alias = ALIAS.matcher(rest);
                    if (alias.find()) {
                        aliases.add(alias.group(1));
                        aliases.add(alias.group(1) + "_index");
                        from += alias.end();
                    }
                } else if ("each".equals(kind)) {
                    aliases.add("it");
                } else if ("let".equals(kind)) {
                    var let = LET.matcher(rest);
                    while (let.find()) {
                        aliases.add(let.group(1));
                    }
                }
            }
            if (!foreign(source, from, m.end(1))) {
                unknown(source, from, m.end(1), aliases, problems);
            }
        }
        var rest = source.indexOf("{{", last);
        if (rest >= 0) {
            var end = source.indexOf('\n', rest) < 0 ? source.length() : source.indexOf('\n', rest);
            var text = source.substring(rest, end);
            problems.add(new TemplateProblemDto("syntax", text, rest, end, "{{ isn't closed.", text.stripTrailing() + " }}", "Close it"));
        }
        if (words) {
            words(source, last, rest < 0 ? source.length() : rest, scope, problems);
        }
        if (!open.isEmpty()) {
            var at = open.peek();
            problems.add(new TemplateProblemDto("syntax", source.substring(at[0], at[1]), at[0], at[1], "{{#" + names.peek() + "}} isn't closed.", null, null));
        }
        return problems;
    }

    /** The mistakes in a condition, which is one expression. */
    public List<TemplateProblemDto> conditionProblems(String source, TemplateScope scope) {
        var text = expression(source);
        if (text == null) {
            return problems(source, scope, false);
        }
        var problems = new ArrayList<TemplateProblemDto>();
        unknown(text, 0, text.length(), Set.of(), problems);
        syntax(text, problems);
        if (problems.isEmpty() && !text.isBlank() && !templates.isExpression(text.strip())) {
            var start = text.indexOf(text.strip());
            problems.add(new TemplateProblemDto("syntax", text.strip(), start, start + text.strip().length(), "This can't be read as a condition.", null, null));
        }
        return problems;
    }

    /** The values a condition goes by, with what they are now. */
    public List<TemplatePartDto> parts(String source, TemplateScope scope) {
        var text = expression(source);
        var parts = new LinkedHashMap<String, TemplatePartDto>();
        for (var path : text == null ? pathsInTags(source) : paths(text, 0, text.length())) {
            var root = path.getFirst().text();
            if (path.getFirst().call() || !templates.rootNames().contains(root) || broken(path) != null) {
                continue;
            }
            var written = String.join(".", path.stream().map(Segment::text).toList());
            parts.computeIfAbsent(written, w -> new TemplatePartDto(w, label(path, scope), StringUtils.trimToNull(templates.render("{{ " + w + " }}", scope, () -> ""))));
        }
        return List.copyOf(parts.values());
    }

    /** {@code source} with a single tag's {@code {{ }}} blanked out, so every place in it stays the same; null when it is a whole template. */
    @Nullable
    private static String expression(String source) {
        if (!source.contains("{{") && !source.contains("}}")) {
            return source;
        }
        var bare = source.strip();
        if (bare.startsWith("{{") && bare.indexOf("{{", 2) < 0 && (bare.indexOf("}}") < 0 || bare.indexOf("}}") == bare.length() - 2)
                && !bare.substring(2).strip().startsWith("#")) {
            return source.replace("{{", "  ").replace("}}", "  ");
        }
        return null;
    }

    private List<List<Segment>> pathsInTags(String source) {
        var result = new ArrayList<List<Segment>>();
        var m = TAG.matcher(source);
        while (m.find()) {
            var section = SECTION.matcher(m.group(1));
            result.addAll(paths(source, m.start(1) + (section.find() ? section.end() : 0), m.end(1)));
        }
        return result;
    }

    private void words(String source, int from, int to, TemplateScope scope, List<TemplateProblemDto> problems) {
        for (var word : ALSO_WORDS) {
            var m = Pattern.compile("\\b" + word + "\\b").matcher(source).region(from, to);
            var value = m.find() ? templates.root(word, scope) : null;
            if (value != null) {
                problems.add(new TemplateProblemDto("word", word, m.start(), m.end(), word + " is also a value.", "{{ " + word + " }}", "Use " + value));
            }
        }
    }

    // ── names ────────────────────────────────────────────────────────────────

    private void unknown(String source, int from, int to, Set<String> aliases, List<TemplateProblemDto> problems) {
        for (var path : paths(source, from, to)) {
            var root = path.getFirst();
            if (aliases.contains(root.name())) {
                continue;
            }
            var broken = broken(path);
            if (broken != null) {
                var near = nearest(broken.segment().name(), broken.known());
                problems.add(new TemplateProblemDto("unknown", broken.segment().name(), broken.segment().start(), broken.segment().start() + broken.segment().name().length(),
                        broken.segment().name() + " doesn't exist.", near, near == null ? null : "Change to " + near));
            }
        }
    }

    /** Whether a tag is another program's own, such as Home Assistant's: it pipes a value or calls a function we don't have. */
    private boolean foreign(String source, int from, int to) {
        return LONE_PIPE.matcher(source.substring(from, to).replaceAll("'[^']*'", "")).find()
                || paths(source, from, to).stream().anyMatch(p -> p.getFirst().call() && !templates.rootNames().contains(p.getFirst().name()));
    }

    private record Broken(Segment segment, Collection<String> known) {
    }

    /** The first segment that names nothing, with the names there are in its place; null when all exist. Goes by types, so also without a value now. */
    @Nullable
    private Broken broken(List<Segment> path) {
        var root = path.getFirst();
        if (!templates.rootNames().contains(root.text())) {
            return new Broken(root, templates.rootNames());
        }
        Type type = rootType(root.text());
        for (var segment : path.subList(1, path.size())) {
            var raw = raw(type);
            if (raw == Object.class) {
                return null;
            }
            if (Map.class.isAssignableFrom(raw) || Collection.class.isAssignableFrom(raw)) {
                if (segment.call() && !"get".equals(segment.name())) {
                    return null;
                }
                var arguments = type instanceof ParameterizedType p ? p.getActualTypeArguments() : new Type[] { Object.class };
                type = arguments[arguments.length - 1];
                continue;
            }
            if (segment.call() && ON_ANYTHING.contains(segment.name())) {
                return null;
            }
            if (TemplateCatalog.isScalar(raw)) {
                if (!TemplateFunctions.names().contains(segment.name())) {
                    return new Broken(segment, functions(raw));
                }
                type = Object.class;
                continue;
            }
            var method = segment.call() ? null : TemplateCatalog.getter(raw, segment.text());
            if (method == null) {
                if (TemplateFunctions.STRING.contains(segment.name())) {
                    type = Object.class;
                    continue;
                }
                return new Broken(segment, TemplateCatalog.properties(raw).stream().map(TemplateCatalog::propertyName).toList());
            }
            type = method.getGenericReturnType();
        }
        return null;
    }

    private static Collection<String> functions(Class<?> type) {
        var numeric = Number.class.isAssignableFrom(type) || type.isPrimitive() && type != boolean.class;
        return (numeric ? TemplateFunctions.NUMBER : TemplateFunctions.STRING).stream().filter(n -> Character.isLetter(n.charAt(0))).toList();
    }

    private Type rootType(String root) {
        var core = CoreTemplateVariables.TYPES.get(root);
        return core != null ? core : templates.namespaces().stream().filter(n -> n.name().equals(root)).<Type>map(TemplateNamespace::rootType).findFirst().orElse(Object.class);
    }

    private static Class<?> raw(Type type) {
        return type instanceof Class<?> c ? c : type instanceof ParameterizedType p ? (Class<?>) p.getRawType() : Object.class;
    }

    /** The name that looks most like {@code typed}, when one is close enough to be meant. */
    @Nullable
    static String nearest(String typed, Collection<String> known) {
        var lower = typed.toLowerCase(Locale.ROOT);
        var allowed = Math.max(1, typed.length() / 3);
        return known.stream().filter(k -> distance(lower, k) <= allowed || lower.length() >= 3 && k.toLowerCase(Locale.ROOT).startsWith(lower))
                    .min(Comparator.comparingInt((String k) -> distance(lower, k)).thenComparing(Comparator.naturalOrder())).orElse(null);
    }

    private static int distance(String lower, String known) {
        return StringUtils.getLevenshteinDistance(lower, known.toLowerCase(Locale.ROOT));
    }

    private String label(List<Segment> path, TemplateScope scope) {
        var root = path.getFirst().text();
        var core = CoreTemplateVariables.TYPES.containsKey(root);
        if (path.size() == 1) {
            return core ? (TemplateNames.coreTitle(root) + ' ' + TemplateNames.coreProperty(root)).strip() : TemplateNames.group(root);
        }
        var words = new ArrayList<String>();
        if (core) {
            words.add(TemplateNames.coreTitle(root));
        }
        var written = new StringBuilder(root);
        for (var segment : path.subList(1, path.size())) {
            var container = TemplateCatalog.split(written.toString());
            written.append('.').append(segment.text());
            var type = typeAt(path, container.size());
            if (Map.class.isAssignableFrom(type) || Collection.class.isAssignableFrom(type)) {
                if (!words.isEmpty()) {
                    words.removeLast(); // "channel" says less than which channel
                }
                var value = templates.resolve(TemplateCatalog.split(written.toString()), scope);
                var key = segment.text().replaceAll("^get\\('?(.*?)'?\\)$", "$1");
                if ("running".equals(container.getLast())) {
                    words.add(key + " running");
                    continue;
                }
                words.add(value == null || TemplateCatalog.isScalar(value.getClass()) ? key : StringUtils.defaultIfBlank(String.valueOf(value), key));
            } else if (!segment.call()) {
                words.add(TemplateNames.words(segment.text()));
            }
        }
        if (path.size() == 2 && "connected".equals(path.getLast().text())) {
            words.addFirst(TemplateNames.group(root));
        }
        return StringUtils.capitalize(String.join(" ", words));
    }

    /** The type of the first {@code count} segments of a path that exists. */
    private Class<?> typeAt(List<Segment> path, int count) {
        Type type = rootType(path.getFirst().text());
        for (var segment : path.subList(1, Math.min(count, path.size()))) {
            var raw = raw(type);
            if (Map.class.isAssignableFrom(raw) || Collection.class.isAssignableFrom(raw)) {
                type = type instanceof ParameterizedType p ? p.getActualTypeArguments()[p.getActualTypeArguments().length - 1] : Object.class;
            } else {
                var method = TemplateCatalog.isScalar(raw) || segment.call() ? null : TemplateCatalog.getter(raw, segment.text());
                type = method == null ? Object.class : method.getGenericReturnType();
            }
        }
        return raw(type);
    }

    // ── reading an expression ────────────────────────────────────────────────

    /** Every name in {@code source} between {@code from} and {@code to}, those in a function's arguments too; what is in quotes is text. */
    private static List<List<Segment>> paths(String source, int from, int to) {
        var result = new ArrayList<List<Segment>>();
        var i = from;
        while (i < to) {
            var c = source.charAt(i);
            if (c == '\'' || c == '"') {
                i = closing(source, i, to) + 1;
            } else if (Character.isDigit(c)) {
                while (i < to && (Character.isLetterOrDigit(source.charAt(i)) || source.charAt(i) == '.')) {
                    i++;
                }
            } else if (source.startsWith(TemplateFunctions.MATH_NAMESPACE + ":", i)) {
                i += TemplateFunctions.MATH_NAMESPACE.length() + 1;
                i = name(source, i, to);
            } else if (Character.isJavaIdentifierStart(c)) {
                var path = new ArrayList<Segment>();
                while (true) {
                    var start = i;
                    i = name(source, i, to);
                    var call = i < to && source.charAt(i) == '(';
                    if (call) {
                        var end = Math.min(parenthesis(source, i, to), to);
                        result.addAll(paths(source, i + 1, end));
                        i = Math.min(end + 1, to);
                    }
                    path.add(new Segment(source.substring(start, i), start, call));
                    if (i + 1 >= to || source.charAt(i) != '.' || !Character.isJavaIdentifierStart(source.charAt(i + 1))) {
                        break;
                    }
                    i++;
                }
                if (path.size() > 1 || !RESERVED.contains(path.getFirst().text())) {
                    result.add(path);
                }
            } else {
                i++;
            }
        }
        return result;
    }

    private static int name(String source, int from, int to) {
        var i = from;
        while (i < to && Character.isJavaIdentifierPart(source.charAt(i))) {
            i++;
        }
        return i;
    }

    private static int closing(String source, int quote, int to) {
        var end = source.indexOf(source.charAt(quote), quote + 1);
        return end < 0 || end >= to ? to : end;
    }

    private static int parenthesis(String source, int open, int to) {
        var depth = 0;
        for (var i = open; i < to; i++) {
            var c = source.charAt(i);
            if (c == '\'' || c == '"') {
                i = closing(source, i, to);
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return i;
            }
        }
        return to;
    }

    private static final Pattern DANGLING = Pattern.compile("(&&|\\|\\||[=!<>]=|[<>!?:]|\\b(?:and|or|eq|ne|gt|ge|lt|le|is))\\s*$");
    private static final Pattern LEADING = Pattern.compile("^\\s*(&&|\\|\\||[=!<>]=|[<>?:]|(?:and|or|eq|ne|gt|ge|lt|le|is)\\b)");

    private static void syntax(String text, List<TemplateProblemDto> problems) {
        var open = new ArrayDeque<Integer>();
        for (var i = 0; i < text.length(); i++) {
            var c = text.charAt(i);
            if (c == '\'' || c == '"') {
                var end = closing(text, i, text.length());
                if (end == text.length()) {
                    problems.add(new TemplateProblemDto("syntax", text.substring(i), i, end, "The text in quotes isn't closed.", text.substring(i) + c, "Close it"));
                    return;
                }
                i = end;
            } else if (c == '(') {
                open.push(i);
            } else if (c == ')') {
                if (open.isEmpty()) {
                    problems.add(new TemplateProblemDto("syntax", ")", i, i + 1, "This ) closes nothing.", "", "Remove it"));
                    return;
                }
                open.pop();
            }
        }
        if (!open.isEmpty()) {
            var at = open.pop();
            problems.add(new TemplateProblemDto("syntax", text.substring(at), at, text.length(), "The ( isn't closed.", text.substring(at).stripTrailing() + ")", "Close it"));
        }
        for (var pattern : List.of(DANGLING, LEADING)) {
            var m = pattern.matcher(text);
            if (m.find()) {
                problems.add(new TemplateProblemDto("syntax", m.group(1), m.start(1), m.end(1), "Something is missing " + (pattern == DANGLING ? "after " : "before ") + m.group(1) + ".", null, null));
                return;
            }
        }
    }
}
