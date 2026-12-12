package com.getpcpanel.profile;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.quarkus.jackson.ObjectMapperCustomizer;
import jakarta.inject.Singleton;

/**
 * Reads an enum value this version does not know as the enum's {@code @JsonEnumDefaultValue}, so a save written by a
 * newer version (a light mode added since) still loads. Only enums that name a default are affected; any other unknown
 * value still fails as before.
 */
@Singleton
public class UnknownEnumDefaults implements ObjectMapperCustomizer {
    @Override
    public void customize(ObjectMapper mapper) {
        mapper.enable(DeserializationFeature.READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE);
    }
}
