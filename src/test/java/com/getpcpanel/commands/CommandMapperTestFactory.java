package com.getpcpanel.commands;

import java.util.List;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds an {@link ObjectMapper} wired for the command polymorphism exactly as the app does, for
 * command-family tests that live outside the {@code com.getpcpanel.commands} package. It supplies
 * the given {@link CommandModule}s to a {@link CommandSubtypeRegistrar} and applies its
 * customization — the same path the Quarkus {@code @All} injection drives at runtime — so those
 * tests do not need access to the registrar's package-private module list.
 */
public final class CommandMapperTestFactory {
    private CommandMapperTestFactory() {
    }

    public static ObjectMapper mapperFor(CommandModule... modules) {
        var mapper = JsonMapper.builderWithJackson2Defaults().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        var registrar = new CommandSubtypeRegistrar();
        registrar.modules = List.of(modules);
        registrar.customize(mapper);
        return mapper.build();
    }
}
