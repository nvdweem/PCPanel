package com.getpcpanel.device.provider.midi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import com.getpcpanel.device.provider.DeviceProviderRegistry;
import com.getpcpanel.device.provider.midi.MidiTransport.MidiMessage;
import com.getpcpanel.device.provider.midi.template.LearnedSource;
import com.getpcpanel.rest.model.dto.LearnedSourceDto;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * Learning sessions of the template builder: while one runs for a device, every control that device sends from is kept
 * with a guess of what it is. The builder polls it; a session nobody polled for a minute ends on the next message.
 */
@Log4j2
@ApplicationScoped
public class MidiLearnService {
    /** A session not polled for this long ended with its builder (polls come 4 times a second); the device runs its actions again. */
    static final long IDLE_NANOS = 5_000_000_000L;

    @Inject DeviceProviderRegistry providers;

    private BiFunction<String, Consumer<MidiMessage>, Optional<AutoCloseable>> learn;
    private LongSupplier clock = System::nanoTime;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    private final class Session {
        final String device;
        final Map<String, LearnedSource> sources = new LinkedHashMap<>();
        volatile long polledAt = clock.getAsLong();
        AutoCloseable handle;

        Session(String device) {
            this.device = device;
        }

        void onMessage(MidiMessage message) {
            if (clock.getAsLong() - polledAt > IDLE_NANOS) {
                stop(device);
                return;
            }
            LearnedSource.keyOf(message).ifPresent(key -> {
                synchronized (sources) {
                    sources.computeIfAbsent(key, LearnedSource::new).add(message);
                }
            });
        }
    }

    MidiLearnService() {
    }

    MidiLearnService(BiFunction<String, Consumer<MidiMessage>, Optional<AutoCloseable>> learn, LongSupplier clock) {
        this.learn = learn;
        this.clock = clock;
    }

    @PostConstruct
    void init() {
        learn = (device, listener) -> providers.find(MidiProvider.PROVIDER_ID, MidiProvider.class).flatMap(p -> p.learn(device, listener));
    }

    /** Starts (or restarts, empty) learning from device {@code device}; false when there is no such MIDI device. */
    public synchronized boolean start(String device) {
        stop(device);
        var session = new Session(device);
        var handle = learn.apply(device, session::onMessage);
        if (handle.isEmpty()) {
            return false;
        }
        session.handle = handle.get();
        sessions.put(device, session);
        return true;
    }

    /** Whether something is learning from device {@code device} now: it read what was learned a moment ago. */
    public boolean isLearning(String device) {
        var session = sessions.get(device);
        return session != null && clock.getAsLong() - session.polledAt <= IDLE_NANOS;
    }

    /** What device {@code device} sent from since learning started, in the order the controls were first used; empty when not learning. */
    public Optional<List<LearnedSourceDto>> poll(String device) {
        var session = sessions.get(device);
        if (session == null) {
            return Optional.empty();
        }
        session.polledAt = clock.getAsLong();
        synchronized (session.sources) {
            var result = new ArrayList<LearnedSourceDto>();
            session.sources.values().forEach(s -> result.add(new LearnedSourceDto(s.key(), s.kind().name(), s.binding(), s.lastValue(), s.count())));
            return Optional.of(result);
        }
    }

    public synchronized void stop(String device) {
        var session = sessions.remove(device);
        if (session != null && session.handle != null) {
            try {
                session.handle.close();
            } catch (Exception e) {
                log.debug("Stopping learning on {}: {}", device, e.getMessage());
            }
        }
    }
}
