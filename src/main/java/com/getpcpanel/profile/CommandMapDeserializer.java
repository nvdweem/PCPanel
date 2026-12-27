package com.getpcpanel.profile;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nonnull;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.CommandConverter;

import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.EntryStream;
import one.util.streamex.IntStreamEx;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.ValueNode;

@Log4j2
@RequiredArgsConstructor
public class CommandMapDeserializer extends ValueDeserializer<Map<Integer, Commands>> {
    private final ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();

    @Override
    public Map<Integer, Commands> deserialize(JsonParser p, DeserializationContext ctxt) {
        if (p.currentToken() == JsonToken.START_ARRAY) {
            return readOldFormat(p);
        }
        var tree = p.<ObjectNode>readValueAsTree();

        try {
            var newType = new TypeReference<Map<Integer, Commands>>() {
            };
            return ctxt.readTreeAsValue(tree, mapper.constructType(newType));
        } catch (Exception e) {
            // Read old format
            var oldType = new TypeReference<Map<Integer, Command>>() {
            };
            try {
                var result = ctxt.<Map<Integer, Command>>readTreeAsValue(tree, mapper.constructType(oldType));
                SaveService.encounterOldVersion("1.6");
                return convertMapToMapWithCommands(result);
            } catch (JacksonException ex) {
                log.error("Unable to read old format", ex);
                log.error("And unable to read new format", e);
            }
            throw new RuntimeException(e);
        }
    }

    @Nonnull
    private Map<Integer, Commands> convertMapToMapWithCommands(@Nonnull Map<Integer, Command> result) {
        return EntryStream.of(result).mapValues(cmd -> new Commands(List.of(cmd), CommandsType.allAtOnce)).toMap();
    }

    @Nonnull
    private Map<Integer, Commands> readOldFormat(@Nonnull JsonParser p) {
        var result = new HashMap<Integer, Commands>();
        var arr = p.<JsonNode>readValueAsTree();
        IntStreamEx.range(arr.size())
                   .mapToEntry(t -> t, arr::get)
                   .mapValues(tn -> IntStreamEx.range(tn.size()).mapToObj(tn::get).select(ValueNode.class).map(n -> n.asString("")).toArray(String[]::new))
                   .mapValues(CommandConverter::convert)
                   .nonNullValues()
                   .mapValues(cmd -> new Commands(List.of(cmd), CommandsType.allAtOnce))
                   .into(result);
        return result;
    }
}
