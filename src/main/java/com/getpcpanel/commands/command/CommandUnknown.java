package com.getpcpanel.commands.command;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.ToString;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.JacksonSerializable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.jsontype.TypeSerializer;

/**
 * A saved command whose {@code _type} this build does not know, such as one added by a newer version. It does
 * nothing, and it is written back exactly as it was read, {@code _type} included, so going back to an older build
 * neither fails to read the configuration nor drops the command. {@link com.getpcpanel.commands.CommandSubtypeRegistrar}
 * reads every unknown id as this.
 */
@ToString(callSuper = true)
@JsonIgnoreProperties(value = {}, allowGetters = false) // replaces Command's: this keeps its _type
public final class CommandUnknown extends Command implements ButtonAction, DialAction, JacksonSerializable {
    private final Map<String, JsonNode> properties = new LinkedHashMap<>();

    @JsonAnySetter
    void set(String name, JsonNode value) {
        properties.put(name, value);
    }

    /** The {@code _type} it was saved with. */
    public String type() {
        var type = properties.get(TYPE_PROPERTY);
        return type == null ? "" : type.asString("");
    }

    @Override
    public void serialize(JsonGenerator gen, SerializationContext serializers) {
        gen.writeStartObject();
        for (var property : properties.entrySet()) {
            gen.writeName(property.getKey());
            gen.writePOJO(property.getValue());
        }
        gen.writeEndObject();
    }

    /** Written as read: the saved {@code _type} is one of its properties, so no type id is added. */
    @Override
    public void serializeWithType(JsonGenerator gen, SerializationContext serializers, TypeSerializer typeSer) {
        serialize(gen, serializers);
    }

    @Override
    public void execute() {
    }

    @Override
    public void execute(DialActionParameters context) {
    }

    @Override
    public Runnable toRunnable() {
        return ButtonAction.super.toRunnable();
    }

    @Override
    public boolean hasOverlay() {
        return false;
    }

    @Override
    public DialCommandParams getDialParams() {
        return DialCommandParams.DEFAULT;
    }

    @Override
    public String buildLabel() {
        return "Unknown action (" + type() + ")";
    }
}
