package dev.niels.wavelink.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.niels.wavelink.impl.model.WaveLinkApp;
import dev.niels.wavelink.impl.model.WaveLinkChannel;
import dev.niels.wavelink.impl.model.WaveLinkEffect;
import dev.niels.wavelink.impl.model.WaveLinkMix;
import dev.niels.wavelink.impl.model.WaveLinkOutput;
import dev.niels.wavelink.impl.model.WaveLinkOutputDevice;
import dev.niels.wavelink.impl.rpc.WaveLinkChannelChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkJsonRpcCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkMixChangedCommand;
import dev.niels.wavelink.impl.rpc.WaveLinkOutputDeviceChangedCommand;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wave Link reports a level and a mute in messages of their own, even when both were set in one. The messages here are
 * as Wave Link sends them.
 */
class WaveLinkPartialPushTest {
    private static final WaveLinkMix STREAM = new WaveLinkMix("stream", "Stream", 0.4, true, null);
    private final ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private WaveLinkClientImpl client;

    @BeforeEach
    void setUp() {
        client = new WaveLinkClientImpl(false) {
        };
        client.updateChannels(List.of(new WaveLinkChannel("music", "Music", "Software", List.of(new WaveLinkMix("main", null, 1d, false, null), STREAM), 0.5, false,
                List.of(WaveLinkApp.EMPTY), List.of(new WaveLinkEffect("eq", "EQ", true)), null)));
        client.updateMixes(List.of(new WaveLinkMix("main", "Main", 1d, false, null)));
        client.getOutputDevices().put("out", new WaveLinkOutputDevice("out", "Speakers", true,
                List.of(new WaveLinkOutput("out", "Speakers", false, 1d, "main"), new WaveLinkOutput("second", "Second", true, 0.3, "stream"))));
    }

    private void push(WaveLinkJsonRpcCommand<?, ?> command, String params) {
        client.onCommand(mapper.readerForUpdating(command).readValue("{\"params\":" + params + "}"));
    }

    @Test
    void aChannelKeepsItsMuteWhenTheLevelChangesAndItsLevelWhenTheMuteChanges() {
        push(new WaveLinkChannelChangedCommand(), "{\"id\":\"music\",\"name\":\"Music\",\"type\":\"Software\",\"isMuted\":true}");
        push(new WaveLinkChannelChangedCommand(), "{\"id\":\"music\",\"name\":\"Music\",\"type\":\"Software\",\"level\":0}");
        assertEquals(true, client.getChannelFromId("music").isMuted());
        push(new WaveLinkChannelChangedCommand(), "{\"id\":\"music\",\"name\":\"Music\",\"type\":\"Software\",\"isMuted\":false}");

        var channel = client.getChannelFromId("music");
        assertEquals(false, channel.isMuted());
        assertEquals(0d, channel.level());
        assertEquals(2, channel.mixes().size());
        assertEquals(1, channel.effects().size());
        assertEquals(1, channel.apps().size());
    }

    @Test
    void aChannelInOneMixLeavesItsOtherMixesAndItsOwnLevelAlone() {
        push(new WaveLinkChannelChangedCommand(), "{\"id\":\"music\",\"mixes\":[{\"id\":\"main\",\"level\":0.9}]}");

        var channel = client.getChannelFromId("music");
        assertEquals(0.5, channel.level());
        assertEquals(new WaveLinkMix("main", null, 0.9, false, null), channel.findMix("main").orElseThrow());
        assertEquals(STREAM, channel.findMix("stream").orElseThrow());
    }

    @Test
    void aMixKeepsItsMuteAndItsLevel() {
        push(new WaveLinkMixChangedCommand(), "{\"id\":\"main\",\"name\":\"Main\",\"isMuted\":true}");
        push(new WaveLinkMixChangedCommand(), "{\"id\":\"main\",\"name\":\"Main\",\"level\":0.2}");
        assertEquals(new WaveLinkMix("main", "Main", 0.2, true, null), client.getMixFromId("main"));
    }

    @Test
    void anOutputKeepsItsMuteItsMixAndTheOtherOutputs() {
        push(new WaveLinkOutputDeviceChangedCommand(), "{\"id\":\"out\",\"outputs\":[{\"id\":\"out\",\"isMuted\":true}]}");
        push(new WaveLinkOutputDeviceChangedCommand(), "{\"id\":\"out\",\"outputs\":[{\"id\":\"out\",\"level\":0.2}]}");

        var device = client.getOutputDeviceFromId("out");
        assertEquals("Speakers", device.name());
        assertTrue(device.isWaveDevice());
        assertEquals(List.of(new WaveLinkOutput("out", "Speakers", true, 0.2, "main"), new WaveLinkOutput("second", "Second", true, 0.3, "stream")), device.outputs());
    }
}
