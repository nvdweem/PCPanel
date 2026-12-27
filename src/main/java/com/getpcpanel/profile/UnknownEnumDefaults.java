package com.getpcpanel.profile;

import io.quarkus.jackson.JsonMapperBuilderCustomizer;
import jakarta.inject.Singleton;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads an enum value this version does not know as the enum's {@code @JsonEnumDefaultValue}, so a save written by a
 * newer version (a light mode added since) still loads. Only enums that name a default are affected; any other unknown
 * value still fails as before.
 */
@Singleton
public class UnknownEnumDefaults implements JsonMapperBuilderCustomizer {
    @Override
    public void customize(JsonMapper.Builder mapper) {
        mapper.enable(EnumFeature.READ_UNKNOWN_ENUM_VALUES_USING_DEFAULT_VALUE);
    }
}
