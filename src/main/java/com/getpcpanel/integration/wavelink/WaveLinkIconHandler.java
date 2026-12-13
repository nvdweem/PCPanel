package com.getpcpanel.integration.wavelink;

import com.getpcpanel.util.image.ArgbImage;
import java.util.Optional;

import javax.annotation.Nullable;

import com.getpcpanel.commands.IIconHandler;
import com.getpcpanel.commands.IconService;
import com.getpcpanel.integration.wavelink.command.CommandWaveLink;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkAddFocusToChannel;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkChange;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkChannelEffect;
import com.getpcpanel.integration.wavelink.command.CommandWaveLinkMainOutput;
import com.getpcpanel.util.image.PngDecoder;

import dev.niels.wavelink.impl.model.WaveLinkChannel;
import dev.niels.wavelink.impl.model.WaveLinkImage;
import dev.niels.wavelink.impl.model.WaveLinkMix;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

@Log4j2
@ApplicationScoped
class WaveLinkIconHandler implements IIconHandler<CommandWaveLink> {
    @Inject
    WaveLinkService waveLinkService;
    @Inject
    IconService iconService;

    @Override
    public Class<CommandWaveLink> getCommandClass() {
        return CommandWaveLink.class;
    }

    @Override
    @Nullable
    public Optional<ArgbImage> supplyImage(CommandWaveLink cmd) {
        if (cmd instanceof CommandWaveLinkMainOutput) {
            return Optional.of(outputImage());
        } else if (cmd instanceof CommandWaveLinkChannelEffect ce) {
            return channelImage(ce.getChannelId());
        } else if (cmd instanceof CommandWaveLinkChange c) {
            return fromChange(c);
        } else if (cmd instanceof CommandWaveLinkAddFocusToChannel ac) {
            return channelImage(ac.getId());
        }
        return Optional.empty();
    }

    @Nullable
    private Optional<ArgbImage> fromChange(CommandWaveLinkChange change) {
        switch (change.getCommandType()) {
            case Channel, Mix -> {
                return channelImage(change.getId1());
            }
            case MixMaster -> {
                return mixImage(change.getId1());
            }
            case Output -> {
                return Optional.of(outputImage());
            }
        }
        return Optional.empty();
    }

    private Optional<ArgbImage> channelImage(@Nullable String id) {
        return Optional.ofNullable(waveLinkService.getChannels().get(id))
                       .map(WaveLinkChannel::image)
                       .map(WaveLinkImage::pngBytes)
                       .map(PngDecoder::decode);
    }

    private Optional<ArgbImage> mixImage(@Nullable String id) {
        return Optional.ofNullable(waveLinkService.getMixes().get(id))
                       .map(WaveLinkMix::image)
                       .map(WaveLinkImage::pngBytes)
                       .map(PngDecoder::decode);
    }

    private ArgbImage outputImage() {
        return iconService.DEVICE;
    }
}
