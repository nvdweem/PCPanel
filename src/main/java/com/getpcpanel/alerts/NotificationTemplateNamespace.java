package com.getpcpanel.alerts;

import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;

import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * {@code {{ notification.… }}}: in the text a display shows for a notification, the app it is about and, as far as its
 * trigger tells them, how many wait and the title and text of the newest. Only there: the notification is set for the
 * one render ({@link #with}), and the variables offered are those of its trigger.
 */
@ApplicationScoped
public class NotificationTemplateNamespace implements TemplateNamespace {
    private static final ThreadLocal<NotificationVars> CURRENT = new ThreadLocal<>();

    /** Runs {@code render} with {@code vars} as the notification its templates see. */
    public static <T> T with(NotificationVars vars, Supplier<T> render) {
        var before = CURRENT.get();
        CURRENT.set(vars);
        try {
            return render.get();
        } finally {
            if (before == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(before);
            }
        }
    }

    @Override
    public String name() {
        return "notification";
    }

    @Override
    public Class<?> rootType() {
        return Full.class;
    }

    @Override
    public boolean listed(TemplateScope scope) {
        return CURRENT.get() != null;
    }

    @Override
    @Nullable
    public Object root(TemplateScope scope) {
        var vars = CURRENT.get();
        if (vars == null) {
            return null;
        }
        var trigger = vars.trigger() == null ? null : AlertTrigger.valueOf(vars.trigger());
        if (trigger == AlertTrigger.NOTIFICATION) {
            return new Full(vars);
        }
        if (trigger == AlertTrigger.WINDOW_TITLE) {
            return new Titled(vars);
        }
        return new App(vars);
    }

    /** For a trigger that tells only the app: a taskbar flash, the microphone in use. */
    @TemplateData
    @RegisterForReflection
    @TemplateDoc("The notification this text is for")
    public static class App {
        protected final NotificationVars vars;

        App(NotificationVars vars) {
            this.vars = vars;
        }

        @TemplateDoc("The name of the app that sends the notification")
        @Nullable
        public String getApp() {
            return vars.app();
        }
    }

    /** A window title: the title that matched and the number in it. */
    @TemplateData
    @RegisterForReflection
    @TemplateDoc("The notification this text is for")
    public static class Titled extends App {
        Titled(NotificationVars vars) {
            super(vars);
        }

        @TemplateDoc("The number in the window title, such as the 3 of (3)")
        @Nullable
        public Integer getCount() {
            return vars.count();
        }

        @TemplateDoc("The window title")
        @Nullable
        public String getTitle() {
            return vars.title();
        }
    }

    /** A notification of the app: how many wait, and the newest one's title and text. */
    @TemplateData
    @RegisterForReflection
    @TemplateDoc("The notification this text is for")
    public static class Full extends Titled {
        Full(NotificationVars vars) {
            super(vars);
        }

        @Override
        @TemplateDoc("How many notifications of the app wait in the notification center")
        @Nullable
        public Integer getCount() {
            return vars.count();
        }

        @Override
        @TemplateDoc("The title of the newest one; for a chat app, who sent it")
        @Nullable
        public String getTitle() {
            return vars.title();
        }

        @TemplateDoc("The text of the newest one")
        @Nullable
        public String getText() {
            return vars.text();
        }
    }
}
