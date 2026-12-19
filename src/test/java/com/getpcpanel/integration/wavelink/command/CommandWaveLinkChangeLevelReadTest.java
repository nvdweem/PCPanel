package com.getpcpanel.integration.wavelink.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.niels.wavelink.impl.model.WaveLinkChannel;
import dev.niels.wavelink.impl.model.WaveLinkMix;

class CommandWaveLinkChangeLevelReadTest {
    private static final WaveLinkChannel CHANNEL = new WaveLinkChannel("ch", "Game", null,
            List.of(new WaveLinkMix("mon", "Monitor", 0.3, false, null)), 0.8, false, List.of(), List.of(), null);

    @Test
    void channelLevel() {
        assertEquals(0.8f, CommandWaveLinkChangeLevel.levelOf(WaveLinkCommandTarget.Channel, "ch", null,
                Map.of("ch", CHANNEL), Map.of(), Map.of(), Map.of()));
    }

    @Test
    void channelMixLevel() {
        assertEquals(0.3f, CommandWaveLinkChangeLevel.levelOf(WaveLinkCommandTarget.Mix, "ch", "mon",
                Map.of("ch", CHANNEL), Map.of(), Map.of(), Map.of()));
    }

    @Test
    void mixMasterLevel() {
        assertEquals(0.6f, CommandWaveLinkChangeLevel.levelOf(WaveLinkCommandTarget.MixMaster, "mon", null,
                Map.of(), Map.of("mon", new WaveLinkMix("mon", "Monitor", 0.6, false, null)), Map.of(), Map.of()));
    }

    @Test
    void unknownTargetIsNull() {
        assertNull(CommandWaveLinkChangeLevel.levelOf(WaveLinkCommandTarget.Channel, "gone", null, Map.of(), Map.of(), Map.of(), Map.of()));
    }
}
