package com.getpcpanel.platform.process;

import java.util.List;

import com.getpcpanel.template.LazyMap;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;

import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** {@code {{ apps.running.get('spotify') }}}: whether a program runs. */
@ApplicationScoped
public class AppsTemplateNamespace implements TemplateNamespace {
    private static final long FIRST_MS = 2_000;

    @Inject RunningApps running;

    @Override
    public String name() {
        return "apps";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Override
    public void prepare(List<String> path) {
        running.names();
        running.awaitFirst(FIRST_MS);
    }

    @Override
    public boolean awaitAsked() {
        return running.awaitFirst(FIRST_MS);
    }

    @Override
    public Object root(TemplateScope scope) {
        return new Root(running);
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("Programs on this computer")
    public static final class Root {
        private final RunningApps running;

        Root(RunningApps running) {
            this.running = running;
        }

        @TemplateDoc("Whether a program runs, by its name (lower case, without .exe)")
        public LazyMap<Boolean> getRunning() {
            return LazyMap.open(running::names, running::isRunning);
        }
    }
}
