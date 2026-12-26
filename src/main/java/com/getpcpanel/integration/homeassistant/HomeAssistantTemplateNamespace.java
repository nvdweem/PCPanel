package com.getpcpanel.integration.homeassistant;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServer;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.template.LazyMap;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;

import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** {@code {{ ha.entity.get('light.desk').on }}}: the entities of the Home Assistant servers, and those servers. */
@ApplicationScoped
public class HomeAssistantTemplateNamespace implements TemplateNamespace {
    private static final long WAIT_MS = 2_000;

    @Inject
    SaveService saveService;
    @Inject
    HomeAssistantStates states;

    @Override
    public String name() {
        return "ha";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Override
    public Object root(TemplateScope scope) {
        return new Root(saveService, states);
    }

    /** The list of entities, or the state of the one looked into. */
    @Override
    public void prepare(List<String> path) {
        var at = path.indexOf("entity");
        if (at != 1 && at != 3) {
            return;
        }
        var server = at == 1 ? null : key(path.get(2));
        if (path.size() == at + 1) {
            states.awaitEntities(server, WAIT_MS);
        } else {
            states.await(server, key(path.get(at + 1)), WAIT_MS);
        }
    }

    private static String key(String segment) {
        return segment.startsWith("get('") && segment.endsWith("')") ? segment.substring(5, segment.length() - 2) : segment;
    }

    @Override
    public boolean awaitAsked() {
        return states.awaitAsked(WAIT_MS);
    }

    /** Any id gives a view, as an entity is only followed once something asks for it. */
    private static LazyMap<EntityView> entities(HomeAssistantStates states, @Nullable String server) {
        return LazyMap.open(() -> states.entities(server).keySet(), id -> new EntityView(states, server, id));
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("Home Assistant entities and servers")
    public static final class Root {
        private final SaveService saveService;
        private final HomeAssistantStates states;

        Root(SaveService saveService, HomeAssistantStates states) {
            this.saveService = saveService;
            this.states = states;
        }

        @TemplateDoc("Entities of the default server, by id, such as get('light.desk')")
        public LazyMap<EntityView> getEntity() {
            return entities(states, null);
        }

        @TemplateDoc("Configured servers, by id")
        public LazyMap<ServerView> getServer() {
            var servers = new LinkedHashMap<String, HomeAssistantServer>();
            saveService.get().getHomeAssistantServers().forEach(s -> servers.put(s.id(), s));
            return LazyMap.of(servers, id -> new ServerView(states, id, servers.get(id).name()));
        }
    }

    @TemplateData
    @RegisterForReflection
    public static final class ServerView {
        private final HomeAssistantStates states;
        private final String id;
        private final String name;

        ServerView(HomeAssistantStates states, String id, String name) {
            this.states = states;
            this.id = id;
            this.name = name;
        }

        @TemplateDoc("Name")
        public String getName() {
            return name;
        }

        @TemplateDoc("Its entities, by id, such as get('light.desk')")
        public LazyMap<EntityView> getEntity() {
            return entities(states, id);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    @TemplateData
    @RegisterForReflection
    public static final class EntityView {
        private final HomeAssistantStates states;
        @Nullable private final String server;
        private final String id;

        EntityView(HomeAssistantStates states, @Nullable String server, String id) {
            this.states = states;
            this.server = server;
            this.id = id;
        }

        @Nullable
        private HaState now() {
            return states.state(server, id);
        }

        @TemplateDoc("Its state, such as on, off or 21.5; empty while it isn't known")
        @Nullable
        public String getState() {
            var now = now();
            return now == null ? null : now.state();
        }

        @TemplateDoc("Whether it is on, open, playing, home, unlocked or active")
        @Nullable
        public Boolean getOn() {
            var now = now();
            return now == null ? null : now.on();
        }

        @TemplateDoc("How far up it is, 0–100: brightness, speed, volume or how far it is open")
        @Nullable
        public Long getPercent() {
            var now = now();
            return now == null ? null : now.percent();
        }

        @TemplateDoc("Name")
        public String getName() {
            var now = now();
            return now == null ? id : String.valueOf(now.attributes().getOrDefault("friendly_name", id));
        }

        @TemplateDoc("Its attributes, by name")
        public Map<String, Object> getAttribute() {
            var now = now();
            return now == null ? Map.of() : now.attributes();
        }

        /** The name for the list in the editor, which must not have every entity followed. */
        @Override
        public String toString() {
            return states.entities(server).getOrDefault(id, id);
        }
    }
}
