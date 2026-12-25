package com.getpcpanel.integration.streamdeck.command;

import java.util.List;

import com.getpcpanel.commands.CommandModule;
import com.getpcpanel.commands.command.Command;

import jakarta.enterprise.context.ApplicationScoped;

/** Stream Deck feature module: registers its command types via the {@link CommandModule} SPI. */
@ApplicationScoped
public class StreamDeckCommandModule implements CommandModule {
    @Override
    public List<Class<? extends Command>> commandTypes() {
        return List.of(CommandStreamDeckAction.class);
    }
}
