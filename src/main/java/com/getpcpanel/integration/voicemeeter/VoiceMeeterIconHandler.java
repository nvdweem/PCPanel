package com.getpcpanel.integration.voicemeeter;

import com.getpcpanel.util.image.ArgbImage;
import java.util.Optional;

import com.getpcpanel.commands.IIconHandler;
import com.getpcpanel.commands.IconService;
import com.getpcpanel.integration.voicemeeter.command.CommandVoiceMeeter;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Supplies the VoiceMeeter icon for any VoiceMeeter command, contributed via the {@link IIconHandler} SPI. */
@ApplicationScoped
class VoiceMeeterIconHandler implements IIconHandler<CommandVoiceMeeter> {
    @Inject
    IconService iconService;

    @Override
    public Class<CommandVoiceMeeter> getCommandClass() {
        return CommandVoiceMeeter.class;
    }

    @Override
    public Optional<ArgbImage> supplyImage(CommandVoiceMeeter cmd) {
        return Optional.ofNullable(iconService.VOICEMEETER);
    }
}
