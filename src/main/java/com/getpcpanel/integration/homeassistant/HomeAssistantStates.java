package com.getpcpanel.integration.homeassistant;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.IntegrationStateChanged.Source;
import com.getpcpanel.integration.StateChangedEvent;
import com.getpcpanel.integration.homeassistant.command.CommandHomeAssistantValue;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServer;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.SaveService.SaveEvent;
import com.getpcpanel.util.concurrent.ReconnectBackoff;

import jakarta.annotation.PreDestroy;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;
import tools.jackson.databind.ObjectMapper;

/**
 * The states of the Home Assistant entities that lights, faders, texts and steps use. Asking never waits: it gives what
 * Home Assistant told last and has it tell the changes from then on. A server is only connected while something asks for
 * one of its entities; an entity nothing asked for in {@link #KEEP_MS} is dropped, except those an action reads, which
 * are followed all the time so their value is there at the first turn.
 */
@Log4j2
@ApplicationScoped
public class HomeAssistantStates {
    static final long KEEP_MS = 60_000;
    /** An entity asked for longer ago without an answer is not worth waiting for: the server is off or away. */
    private static final long NEW_MS = 3_000;
    private static final long TICK_MS = 1_000;
    private static final long PING_MS = 30_000;
    private static final long DEAD_MS = 75_000;
    /** How old the list of all entities may be, which only the template editor and agents ask for. */
    private static final long LIST_MS = 30_000;

    @Inject SaveService saveService;
    @Inject ObjectMapper objectMapper;
    @Inject HomeAssistantService service;
    @Inject Event<StateChangedEvent> changed;
    HomeAssistantSocket.Connector connector = HomeAssistantSocket::open;
    LongSupplier clock = System::currentTimeMillis;

    private final Map<String, Feed> feeds = new ConcurrentHashMap<>();
    @Nullable private ScheduledExecutorService worker;
    @Nullable private ScheduledFuture<?> ticking;

    /** An entity something asked for. */
    private static final class Watch {
        private final long since;
        private volatile long askedAt;
        private volatile boolean kept;
        @Nullable private volatile HaState state;
        /** Released once Home Assistant told the state, or that there is no such entity. */
        private final CountDownLatch told = new CountDownLatch(1);
        /** Its number on the current connection; only the worker touches it. */
        @Nullable private Integer subscription;

        private Watch(long since) {
            this.since = since;
            askedAt = since;
        }
    }

    /** What is known of one server, and the connection it comes in on. */
    private final class Feed implements HomeAssistantSocket.Listener {
        private final HomeAssistantServer server;
        private final Map<String, Watch> watches = new ConcurrentHashMap<>();
        private final ReconnectBackoff backoff = new ReconnectBackoff(1_000, 60_000);
        private volatile Map<String, String> names = Map.of();
        private volatile long namesAt;
        private volatile long namesWantedAt;
        private long pingedAt;
        @Nullable private HomeAssistantSocket socket;
        private boolean ready;
        /** The server did not take the token: asking again only makes it warn its user, until the settings change. */
        private volatile boolean refused;

        private Feed(HomeAssistantServer server) {
            this.server = server;
        }

        /** Runs on the worker: connects or closes as needed, and asks for what is new. */
        private void maintain(long now) {
            watches.values().removeIf(w -> {
                var stale = !w.kept && now - w.askedAt > KEEP_MS;
                if (stale && ready && w.subscription != null) {
                    socket.unsubscribe(w.subscription);
                }
                return stale;
            });
            var wantsNames = namesWantedAt > namesAt;
            if (watches.isEmpty() && now - namesWantedAt > KEEP_MS) {
                close();
                return;
            }
            if (socket == null) {
                if (!refused && backoff.ready(now)) {
                    socket = new HomeAssistantSocket(server, objectMapper, connector, clock, this);
                    socket.connect();
                }
                return;
            }
            if (socket.silentMillis(now) > DEAD_MS) {
                socket.close();
                return;
            }
            if (!ready) {
                return;
            }
            watches.forEach((entity, watch) -> {
                if (watch.subscription == null) {
                    watch.subscription = socket.subscribe(entity);
                }
            });
            if (wantsNames) {
                namesAt = now;
                socket.askEntities();
            }
            if (now - pingedAt > PING_MS) {
                pingedAt = now;
                socket.ping();
            }
        }

        private void close() {
            var open = socket;
            socket = null;
            ready = false;
            if (open != null) {
                open.close();
            }
        }

        private boolean isIdle() {
            return socket == null && watches.isEmpty();
        }

        @Override
        public void ready() {
            onWorker(() -> {
                ready = true;
                backoff.onSuccess();
                maintain(clock.getAsLong());
            });
        }

        @Override
        public void state(String entity, @Nullable HaState state) {
            var watch = watches.get(entity);
            if (watch != null) {
                var before = watch.state;
                watch.state = state;
                watch.told.countDown();
                if (!Objects.equals(before, state)) {
                    changed.fire(new StateChangedEvent(Source.homeAssistant));
                }
            }
        }

        @Override
        public void entities(Map<String, String> all) {
            names = all;
        }

        @Override
        public void closed(boolean wasRefused) {
            onWorker(() -> {
                if (wasRefused) {
                    log.warn("Home Assistant '{}' did not accept its access token, so its states can't be read", server.name());
                    refused = true;
                }
                if (socket == null) {
                    return; // closed here, or already dealt with
                }
                socket = null;
                ready = false;
                namesAt = 0;
                backoff.onFailure(clock.getAsLong());
                var known = watches.values().stream().anyMatch(w -> w.state != null);
                watches.values().forEach(w -> {
                    w.subscription = null;
                    w.state = null; // unknown until it is connected again
                });
                if (known) {
                    changed.fire(new StateChangedEvent(Source.homeAssistant));
                }
            });
        }
    }

    /** The state of {@code entity} as last told, on a blank server the first one that is on; null while it is unknown. */
    @Nullable
    public HaState state(@Nullable String serverId, String entity) {
        var watch = watch(serverId, entity);
        return watch == null ? null : watch.state;
    }

    /** {@link #state}, waiting at most {@code millis} for the first answer. */
    @Nullable
    public HaState await(@Nullable String serverId, String entity, long millis) {
        var watch = watch(serverId, entity);
        if (watch == null) {
            return null;
        }
        waitFor(watch, millis);
        return watch.state;
    }

    /** Waits at most {@code millis} until everything first asked for just now was answered; true when something came in. */
    public boolean awaitAsked(long millis) {
        var deadline = System.currentTimeMillis() + millis;
        var open = feeds.values().stream().filter(f -> !f.refused).flatMap(f -> f.watches.values().stream())
                        .filter(w -> w.told.getCount() > 0 && clock.getAsLong() - w.since < NEW_MS).toList();
        open.forEach(w -> waitFor(w, deadline - System.currentTimeMillis()));
        return open.stream().anyMatch(w -> w.told.getCount() == 0);
    }

    private static void waitFor(Watch watch, long millis) {
        try {
            watch.told.await(Math.max(0, millis), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Every entity of the server by id, with its name, as last told; asking has the list renewed. */
    public Map<String, String> entities(@Nullable String serverId) {
        var feed = feed(serverId);
        if (feed == null) {
            return Map.of();
        }
        var now = clock.getAsLong();
        if (now - feed.namesAt > LIST_MS) {
            feed.namesWantedAt = now;
            wake(feed);
        }
        return feed.names;
    }

    /** {@link #entities}, waiting at most {@code millis} for a first list. */
    public Map<String, String> awaitEntities(@Nullable String serverId, long millis) {
        var deadline = System.currentTimeMillis() + millis;
        var result = entities(serverId);
        while (result.isEmpty() && System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            var feed = feed(serverId);
            if (feed == null) {
                return Map.of();
            }
            result = feed.names;
        }
        return result;
    }

    @Nullable
    private Watch watch(@Nullable String serverId, String entity) {
        var feed = feed(serverId);
        if (feed == null || StringUtils.isBlank(entity)) {
            return null;
        }
        var fresh = !feed.watches.containsKey(entity);
        var watch = feed.watches.computeIfAbsent(entity, e -> new Watch(clock.getAsLong()));
        watch.askedAt = clock.getAsLong();
        if (fresh) {
            wake(feed);
        }
        return watch;
    }

    @Nullable
    private Feed feed(@Nullable String serverId) {
        var client = service.resolve(serverId);
        if (client == null) {
            return null;
        }
        var server = client.getServer();
        return feeds.compute(server.id(), (id, feed) -> {
            if (feed != null && feed.server.equals(server)) {
                return feed;
            }
            if (feed != null) {
                onWorker(feed::close);
            }
            return new Feed(server);
        });
    }

    /** After {@link HomeAssistantService} took over the servers of the save. */
    void onSave(@Observes @Priority(Interceptor.Priority.APPLICATION + 600) SaveEvent event) {
        var servers = saveService.get().getHomeAssistantServers().stream().filter(HomeAssistantServer::enabled)
                                 .collect(Collectors.toMap(HomeAssistantServer::id, s -> s, (a, b) -> a));
        for (var feed : List.copyOf(feeds.values())) {
            if (!Objects.equals(servers.get(feed.server.id()), feed.server) && feeds.remove(feed.server.id(), feed)) {
                onWorker(feed::close);
            }
        }
        followReadEntities();
    }

    /** Follows what the actions of any profile read, and lets go of what none reads any more. */
    private void followReadEntities() {
        var read = new HashMap<Feed, Set<String>>();
        StreamEx.ofValues(saveService.get().getDevices()).flatCollection(d -> d.getProfiles())
                .flatMap(HomeAssistantStates::dialActions)
                .select(CommandHomeAssistantValue.class)
                .filter(c -> StringUtils.isNotBlank(c.getReadEntity()))
                .forEach(c -> {
                    var feed = feed(c.getServer());
                    if (feed != null) {
                        read.computeIfAbsent(feed, f -> ConcurrentHashMap.newKeySet()).add(c.getReadEntity().strip());
                    }
                });
        feeds.values().forEach(feed -> feed.watches.forEach((entity, watch) -> watch.kept = read.getOrDefault(feed, Set.of()).contains(entity)));
        read.forEach((feed, entities) -> entities.forEach(entity -> {
            var watch = watch(feed.server.id(), entity);
            if (watch != null) {
                watch.kept = true;
            }
        }));
    }

    private static StreamEx<Object> dialActions(Profile profile) {
        return StreamEx.ofValues(profile.getDialData()).append(profile.bankCommands()).nonNull().flatCollection(c -> c.getCommands());
    }

    private void wake(Feed feed) {
        onWorker(() -> feed.maintain(clock.getAsLong()));
    }

    ScheduledExecutorService newWorker() {
        return Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().daemon().name("home-assistant-states").unstarted(r));
    }

    private synchronized void onWorker(Runnable work) {
        if (worker == null) {
            worker = newWorker();
        }
        if (worker.isShutdown()) {
            return;
        }
        worker.execute(() -> {
            try {
                work.run();
            } catch (RuntimeException e) {
                log.warn("Unable to follow the states of Home Assistant", e);
            }
        });
        if (ticking == null) {
            ticking = worker.scheduleWithFixedDelay(this::tick, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS);
        }
    }

    private void tick() {
        try {
            var now = clock.getAsLong();
            feeds.values().forEach(f -> f.maintain(now));
            synchronized (this) {
                if (ticking != null && feeds.values().stream().allMatch(Feed::isIdle)) {
                    ticking.cancel(false);
                    ticking = null; // asking for something starts it again
                }
            }
        } catch (RuntimeException e) {
            log.warn("Unable to follow the states of Home Assistant", e);
        }
    }

    @PreDestroy
    synchronized void stop() {
        if (worker != null) {
            worker.execute(() -> feeds.values().forEach(Feed::close));
            worker.shutdown();
        }
    }
}
