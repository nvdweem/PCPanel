package com.getpcpanel.template;

import java.util.List;

import javax.annotation.Nullable;

/**
 * An integration's variables, reachable in templates under {@link #name()} (e.g. {@code {{ wl.channel.music.level }}}).
 *
 * <p>The root is a {@code @TemplateData} view whose getters read the integration's already-held state when a
 * template reaches them. Getters must not do I/O or block: the overlay renders on the device input thread. Every
 * type reachable from {@link #rootType()} needs {@code @TemplateData} (or be a {@link LazyMap}, {@code String},
 * {@code Number} or {@code Boolean}) — {@code TemplateDataCoverageTest} enforces it, since an unregistered type
 * renders on the JVM but not in the native image.
 */
public interface TemplateNamespace {
    String name();

    /** Type of the object {@link #root} returns; used by the coverage test and the variable catalog. */
    Class<?> rootType();

    /** Whether the template editor offers this namespace for {@code scope}; one that only some texts can use says no elsewhere. */
    default boolean listed(TemplateScope scope) {
        return true;
    }

    /**
     * Has what the editor is about to list under {@code path} (such as {@code [ha, entity]}) read first. Unlike a render
     * this may wait a moment, as for a list that is only fetched when someone looks at it.
     */
    default void prepare(List<String> path) {
    }

    /** Waits a moment for what a render asked for the first time, for a preview; whether rendering again may give more. */
    default boolean awaitAsked() {
        return false;
    }

    /** The root view for one render; {@code scope} lets it resolve the control's own {@code target}. */
    @Nullable
    Object root(TemplateScope scope);
}
