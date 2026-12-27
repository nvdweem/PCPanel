package com.getpcpanel.template;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Every value a template can hold, by the types behind it instead of what is there now: the same whether an integration is
 * connected or not, and without telling anything about this PC. {@link TemplateCatalog} lists what there is now.
 */
@ApplicationScoped
public class TemplateReference {
    /** What stands for the name of an entry, such as a member of a voice channel. */
    public static final String KEY = "get('<key>')";
    private static final int MAX_DEPTH = 6;

    @Inject
    TemplateService templates;

    /** Values that belong together, such as those of an integration; {@code name} is how its values start. */
    public record Group(String name, String title, String about) {
    }

    /**
     * @param write how it is written between {@code {{ }}}, with {@link #KEY} for an entry of a list by name
     * @param gives text, number, true or false, a list, or entries (found by a key)
     */
    public record Value(String write, String gives, String about) {
    }

    /** A function: how it is written, after a value unless its name has a colon. */
    public record Function(String write, String about) {
    }

    /** The integrations and other groups of values, and each value that stands on its own. */
    public List<Group> groups() {
        var core = TemplateCatalog.CORE_DOCS.entrySet().stream().sorted(Map.Entry.comparingByKey())
                                            .map(e -> new Group(e.getKey(), TemplateNames.coreTitle(e.getKey()), e.getValue()));
        var others = templates.namespaces().stream().sorted(Comparator.comparing(TemplateNamespace::name))
                              .map(n -> new Group(n.name(), TemplateNames.group(n.name()), docOf(n)));
        return Stream.concat(core, others).toList();
    }

    public List<Function> functions() {
        return Stream.concat(Stream.concat(TemplateFunctions.NUMBER_DOCS.stream().map(d -> new Function(isSign(d) ? d.insert() : "." + d.insert(), d.description() + " (a number)")),
                                     TemplateFunctions.STRING_DOCS.stream().map(d -> new Function("." + d.insert(), d.description() + " (a text)"))),
                             TemplateFunctions.MATH_DOCS.stream().map(d -> new Function(d.insert(), d.description())))
                     .toList();
    }

    private static boolean isSign(TemplateFunctions.Doc doc) {
        return !Character.isLetter(doc.name().charAt(0));
    }

    /** The values that have every word of {@code query} in how they are written or what they are about; when none has, those with the most of them. */
    public List<Value> find(String query) {
        var words = Stream.of(query.toLowerCase(Locale.ROOT).split("[\\s.,]+")).filter(w -> !w.isBlank()).toList();
        if (words.isEmpty()) {
            return List.of();
        }
        var found = new ArrayList<Value>();
        var most = 1L;
        for (var root : roots()) {
            var title = root.title.toLowerCase(Locale.ROOT);
            for (var value : valuesOf(root)) {
                var text = title + ' ' + value.write().toLowerCase(Locale.ROOT) + ' ' + value.about().toLowerCase(Locale.ROOT);
                var has = words.stream().filter(text::contains).count();
                if (has > most) {
                    found.clear();
                    most = has;
                }
                if (has == most) {
                    found.add(value);
                }
            }
        }
        return found;
    }

    private record Root(String name, String title, String about, Type type) {
    }

    private List<Root> roots() {
        var core = CoreTemplateVariables.TYPES.entrySet().stream().sorted(Map.Entry.comparingByKey())
                                              .map(e -> new Root(e.getKey(), TemplateNames.coreTitle(e.getKey()), TemplateCatalog.CORE_DOCS.get(e.getKey()), e.getValue()));
        var others = templates.namespaces().stream().sorted(Comparator.comparing(TemplateNamespace::name))
                              .map(n -> new Root(n.name(), TemplateNames.group(n.name()), docOf(n), n.rootType()));
        return Stream.concat(core, others).toList();
    }

    private static String docOf(TemplateNamespace namespace) {
        var doc = namespace.rootType().getAnnotation(TemplateDoc.class);
        return doc == null ? "" : doc.value();
    }

    private static List<Value> valuesOf(Root root) {
        var result = new ArrayList<Value>();
        walk(root.type, root.name, root.about, new HashSet<>(), 0, result);
        return result;
    }

    private static void walk(Type type, String path, String about, Set<Class<?>> above, int depth, List<Value> result) {
        var raw = TemplateInspector.raw(type);
        if (TemplateCatalog.isScalar(raw)) {
            result.add(new Value(path, gives(raw), about));
            return;
        }
        if (depth >= MAX_DEPTH) {
            return;
        }
        if (Map.class.isAssignableFrom(raw) || Collection.class.isAssignableFrom(raw)) {
            var isMap = Map.class.isAssignableFrom(raw);
            result.add(new Value(path, isMap ? "entries" : "a list", about));
            var element = elementOf(type);
            var write = path + '.' + (isMap ? KEY : "get(0)");
            if (!isMap && TemplateCatalog.isScalar(TemplateInspector.raw(element))) {
                return; // a list of texts is used as a whole
            }
            walk(element, write, about, above, depth + 1, result);
            return;
        }
        if (!above.add(raw)) {
            return; // a view that leads back to itself
        }
        for (var method : TemplateCatalog.properties(raw)) {
            var doc = method.getAnnotation(TemplateDoc.class);
            var name = TemplateCatalog.propertyName(method);
            walk(method.getGenericReturnType(), path + '.' + name, doc == null ? StringUtils.capitalize(TemplateNames.words(name)) : doc.value(), above, depth + 1, result);
        }
        above.remove(raw);
    }

    private static Type elementOf(@Nullable Type type) {
        return type instanceof ParameterizedType p ? p.getActualTypeArguments()[p.getActualTypeArguments().length - 1] : Object.class;
    }

    private static String gives(Class<?> type) {
        return type == boolean.class || type == Boolean.class ? "true or false" : type == Object.class ? "text or number"
                : type == String.class ? "text" : type == char.class ? "text" : "number";
    }
}
