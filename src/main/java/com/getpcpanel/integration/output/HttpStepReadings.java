package com.getpcpanel.integration.output;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.util.LogSafe;
import com.getpcpanel.commands.StepReadingSource;
import com.getpcpanel.commands.StepReadings;
import com.getpcpanel.util.SharedHttpClient;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads URLs for HTTP actions on a control that sends steps: {@code url\nproperty}, where the property (dots for nested
 * ones) picks a number out of a JSON answer and an empty one takes the answer as the number. The URL is asked only when a
 * step needs it, which {@link com.getpcpanel.commands.ValueSteps} does when turning starts after a pause, so the other
 * side isn't asked all day long; the NOW line shows what was read last.
 */
@Log4j2
@ApplicationScoped
public class HttpStepReadings implements StepReadingSource {
    public static final String PREFIX = "http:";
    /** How long a step waits for the answer before it goes on from the value sent last. */
    private static final Duration TIMEOUT = Duration.ofMillis(1500);

    @Inject ObjectMapper mapper;

    private final Map<String, Double> lastRead = new ConcurrentHashMap<>();

    @Override
    public String prefix() {
        return PREFIX;
    }

    @Override
    @Nullable
    public Double latest(String what) {
        return lastRead.get(what);
    }

    @Override
    @Nullable
    public Double read(String what) {
        var url = StringUtils.substringBefore(what, '\n');
        var property = StringUtils.substringAfter(what, '\n');
        try {
            var request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build();
            var response = SharedHttpClient.get().send(request, BodyHandlers.ofString());
            var value = response.statusCode() / 100 == 2 ? StepReadings.number(mapper, response.body(), property) : null;
            if (value != null) {
                lastRead.put(what, value);
            }
            return value;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.debug("Reading {} for a step failed: {}", LogSafe.origin(url), e.getClass().getSimpleName());
            return null;
        }
    }
}
