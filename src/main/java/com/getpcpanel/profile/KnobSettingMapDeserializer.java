package com.getpcpanel.profile;

import java.util.HashMap;
import java.util.Map;

import com.getpcpanel.profile.dto.KnobSetting;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

public class KnobSettingMapDeserializer extends ValueDeserializer<Map<Integer, KnobSetting>> {
    @Override
    public Map<Integer, KnobSetting> deserialize(JsonParser p, DeserializationContext ctxt) {
        if (p.currentToken() == JsonToken.START_ARRAY) {
            return readOldFormat(p);
        }

        var type = new TypeReference<Map<Integer, KnobSetting>>() {
        };
        return p.readValueAs(type);
    }

    private Map<Integer, KnobSetting> readOldFormat(JsonParser p) {
        var result = new HashMap<Integer, KnobSetting>();
        while (p.nextToken() == JsonToken.START_OBJECT) {
            result.put(result.size(), p.readValueAs(KnobSetting.class));
        }
        return result;
    }
}
