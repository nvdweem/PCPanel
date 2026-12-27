package com.getpcpanel.template;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.template.rest.dto.TemplateMatchDto;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Finds values anywhere in the variable tree by what they are called. Names are compared first; only the values of what is
 * shown are read, since reading an entity of Home Assistant has it followed.
 */
@ApplicationScoped
public class TemplateSearch {
    private static final int MAX_CANDIDATES = 20_000;
    private static final int MAX_ENTRIES = 3_000;
    private static final int MAX_DEPTH = 6;

    /** A server that is off would hold up every letter typed, so lists are waited for once in a while only. */
    private static final long WAIT_AGAIN_NS = 30_000_000_000L;

    @Inject
    TemplateService templates;
    @Nullable private volatile Long waitedAt;

    private record Candidate(String group, String title, String property, String insert, @Nullable String description, int depth, Supplier<Object> value) {
    }

    public List<TemplateMatchDto> search(@Nullable String query, TemplateScope scope, int limit) {
        var words = Arrays.stream(StringUtils.defaultString(query).toLowerCase(Locale.ROOT).split("[\\s—]+")).filter(w -> !w.isBlank()).toList();
        if (words.isEmpty() || limit <= 0) {
            return List.of();
        }
        var found = new Collector(words);
        for (var name : CoreTemplateVariables.NAMES.stream().sorted().toList()) {
            var type = CoreTemplateVariables.TYPES.get(name);
            var title = TemplateNames.coreTitle(name);
            found.add(new Candidate(TemplateNames.CORE, title, TemplateNames.coreProperty(name), name, TemplateCatalog.CORE_DOCS.get(name), 0, () -> read(name, scope)));
            if (!TemplateCatalog.isScalar(type)) {
                found.walk(read(name, scope), TemplateNames.CORE, title, name, 1);
            }
        }
        var now = System.nanoTime();
        var wait = waitedAt == null || now - waitedAt > WAIT_AGAIN_NS;
        if (wait) {
            waitedAt = now;
        }
        for (var namespace : templates.namespaces()) {
            if (namespace.listed(scope)) {
                if (wait) {
                    namespace.prepare("ha".equals(namespace.name()) ? List.of("ha", "entity") : List.of(namespace.name()));
                }
                found.walk(read(namespace.name(), scope), namespace.name(), TemplateNames.group(namespace.name()), namespace.name(), 1);
            }
        }
        return found.best(limit);
    }

    @Nullable
    private Object read(String root, TemplateScope scope) {
        try {
            return templates.root(root, scope);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final class Collector {
        private final List<String> words;
        private final List<Candidate> found = new ArrayList<>();
        private int seen;

        Collector(List<String> words) {
            this.words = words;
        }

        void add(Candidate candidate) {
            seen++;
            if (words.stream().allMatch(text(candidate)::contains)) {
                found.add(candidate);
            }
        }

        private static String text(Candidate c) {
            return (TemplateNames.group(c.group()) + ' ' + c.title() + ' ' + c.property() + ' ' + c.insert() + ' ' + StringUtils.defaultString(c.description()))
                    .toLowerCase(Locale.ROOT);
        }

        void walk(@Nullable Object base, String group, String title, String path, int depth) {
            if (base == null || depth > MAX_DEPTH || seen > MAX_CANDIDATES) {
                return;
            }
            for (Method method : TemplateCatalog.properties(base.getClass())) {
                var name = TemplateCatalog.propertyName(method);
                var insert = path + '.' + name;
                var doc = method.getAnnotation(TemplateDoc.class);
                var description = doc == null ? null : doc.value();
                var type = method.getReturnType();
                if (TemplateCatalog.isScalar(type)) {
                    add(new Candidate(group, title, TemplateNames.words(name), insert, description, depth, () -> TemplateCatalog.invoke(method, base)));
                } else if (Map.class.isAssignableFrom(type) || Collection.class.isAssignableFrom(type)) {
                    // what hangs under an entry of a map is only looked into for an entry the search is about
                    if (depth == 1 || !path.contains("get(") || matchesSome(title)) {
                        entries(TemplateCatalog.invoke(method, base), group, depth == 1 ? null : title, insert, depth);
                    }
                } else {
                    var under = TemplateCatalog.invoke(method, base);
                    var own = StringUtils.capitalize(TemplateNames.words(name));
                    walk(under, group, "target".equals(name) ? own : depth == 1 ? own : title + " · " + own, insert, depth + 1);
                }
            }
        }

        private boolean matchesSome(String title) {
            var lower = title.toLowerCase(Locale.ROOT);
            return words.stream().anyMatch(lower::contains);
        }

        private void entries(@Nullable Object container, String group, @Nullable String above, String path, int depth) {
            if (container instanceof Map<?, ?> map) {
                map.entrySet().stream().limit(MAX_ENTRIES).forEach(e -> entry(e.getValue(), String.valueOf(e.getKey()),
                        path + '.' + TemplateCatalog.keyInsert(String.valueOf(e.getKey())), group, above, depth));
            } else if (container instanceof List<?> list) {
                for (var i = 0; i < Math.min(list.size(), MAX_ENTRIES); i++) {
                    entry(list.get(i), String.valueOf(i + 1), path + ".get(" + i + ")", group, above, depth);
                }
            }
        }

        private void entry(@Nullable Object value, String key, String insert, String group, @Nullable String above, int depth) {
            if (value == null || TemplateCatalog.isScalar(value.getClass())) {
                add(new Candidate(group, above == null ? TemplateNames.group(group) : above, key, insert, null, depth + 1, () -> value));
                return;
            }
            var label = StringUtils.defaultIfBlank(String.valueOf(value), key);
            walk(value, group, above == null ? label : above + " · " + label, insert, depth + 1);
        }

        List<TemplateMatchDto> best(int limit) {
            return found.stream().sorted(Comparator.comparingInt(this::rank).thenComparingInt(Candidate::depth).thenComparing(Candidate::title)).limit(limit)
                        .map(c -> {
                            var value = c.value().get();
                            return new TemplateMatchDto(c.group(), c.title(), c.property(), c.insert(), TemplateCatalog.kindOf(value), c.description(),
                                    TemplateCatalog.displayValue(value));
                        }).toList();
        }

        /** Lower is better: a word at the start of the title or property counts most, one only in the description least. */
        private int rank(Candidate c) {
            var title = c.title().toLowerCase(Locale.ROOT);
            var property = c.property().toLowerCase(Locale.ROOT);
            var path = c.insert().toLowerCase(Locale.ROOT);
            var rank = 0;
            for (var word : words) {
                rank += title.startsWith(word) || property.startsWith(word) ? 0
                        : (' ' + title + ' ' + property).contains(' ' + word) ? 1 : title.contains(word) || property.contains(word) ? 2 : path.contains(word) ? 3 : 5;
            }
            return rank;
        }
    }
}
