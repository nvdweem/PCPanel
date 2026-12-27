package com.getpcpanel.profile;

import io.quarkus.jackson.JsonFactoryBuilderCustomizer;
import io.quarkus.jackson.JsonMapperBuilderCustomizer;
import jakarta.inject.Singleton;
import tools.jackson.core.json.JsonFactoryBuilder;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the app's JSON as Jackson 2 read and wrote it. The save file, setups and the UI's contract depend on it: a
 * {@code null} for a number or boolean in an older save reads as its default, enums go by their name (some have a
 * {@code toString} for people), properties keep the order they are declared in, and a {@code /} is written as it is, which
 * the undo history and {@link SaveService#replaceIds} rely on, as they work on the text of the file.
 */
public final class SaveFileJson {
    private SaveFileJson() {
    }

    /** Runs after Quarkus's own customizer, whose defaults are Jackson 3's. */
    @Singleton
    public static class Mapper implements JsonMapperBuilderCustomizer {
        @Override
        public void customize(JsonMapper.Builder builder) {
            builder.configureForJackson2()
                   .enable(MapperFeature.DETECT_PARAMETER_NAMES)
                   .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                   .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS);
        }

        @Override
        public int priority() {
            return MINIMUM_PRIORITY;
        }
    }

    @Singleton
    public static class Factory implements JsonFactoryBuilderCustomizer {
        @Override
        public void customize(JsonFactoryBuilder builder) {
            builder.disable(JsonWriteFeature.ESCAPE_FORWARD_SLASHES).disable(JsonWriteFeature.COMBINE_UNICODE_SURROGATES_IN_UTF8);
        }
    }
}
