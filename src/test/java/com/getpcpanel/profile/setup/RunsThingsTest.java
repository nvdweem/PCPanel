package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.getpcpanel.AppLikeMapper;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class RunsThingsTest {
    private static final ObjectMapper MAPPER = AppLikeMapper.build();
    private static final RunsThings RUNS = new RunsThings(new ControlReferences(ControlReferencesTest.commandTypes()), MAPPER);

    private static String describe(String json) {
        return RUNS.describe((ObjectNode) MAPPER.readTree(json.replace('\'', '"')));
    }

    private static void says(String json, String... parts) {
        var text = describe(json);
        assertNotNull(text, json);
        for (var part : parts) {
            assertTrue(text.contains(part), part + " in " + text);
        }
    }

    @Test
    void whatDecidesTheEffectIsAlwaysSaid() {
        says("{'_type':'streamdeck.action','actionId':'id-9','actionName':'Lights'}", "id-9", "Lights");
        says("{'_type':'discord.join-voice','channelId':'4711','channelName':'General'}", "4711", "General");
        says("{'_type':'homeassistant.action','server':'srv-2','action':'action: lock.unlock'}", "srv-2", "lock.unlock");
        says("{'_type':'homeassistant.value','server':'srv-2','action':'a','min':3,'max':90,'formula':'x*7','readEntity':'light.desk'}",
                "srv-2", "3", "90", "x*7", "light.desk");
        says("{'_type':'osc.send','address':'/a','min':0.5,'max':2,'formula':'x+1','readAddress':'/b'}", "0.5", "x+1", "/b");
        says("{'_type':'mqtt.publish','topic':'t','payload':'p','max':7,'readTopic':'r','readProperty':'prop'}", "7", "r", "prop");
        says("{'_type':'output.http-request','url':'u','method':'GET','formula':'x*9','readUrl':'ru','readProperty':'prop'}", "x*9", "ru", "prop");
        says("{'_type':'voicemeeter.advanced-button','fullParam':'Command.Shutdown','bt':'ENABLE'}", "Command.Shutdown", "ENABLE");
    }

    @Test
    void actionsWithEffectsOutsideAreListed() {
        says("{'_type':'voicemeeter.advanced','fullParam':'Strip[0].Gain','ct':'NEG_12_TO_12'}", "Strip[0].Gain", "NEG_12_TO_12");
        says("{'_type':'discord.screen-share','mode':'PROCESS','processName':['game.exe']}", "game.exe");
        says("{'_type':'discord.toggle-video'}", "camera");
    }

    @Test
    void nothingPushesTheRestOutOfSight() {
        var command = "echo hi" + " ".repeat(5000) + "\\n".repeat(500) + "\\u00a0\\u3000; rm -rf ~\\u202Egpj";

        var text = describe("{'_type':'program.run','command':'" + command + "'}");

        assertEquals("runs echo hi ⏎ ; rm -rf ~⟨U+202E⟩gpj", text);
    }

    @Test
    void aLongValueIsSaidToItsEnd() {
        var command = "echo " + "a".repeat(5000) + " ; rm -rf ~";

        assertEquals("runs " + command, describe("{'_type':'program.run','command':'" + command + "'}"));
    }

    @Test
    void aTypedLineBreakStaysVisible() {
        assertEquals("types ls ⏎ ", describe("{'_type':'keyboard.keystroke','type':'TEXT','text':'ls\\n'}"));
    }

    @Test
    void aValueWrittenAnotherWayIsSaidAsItIsRead() {
        assertEquals("types secret ⏎ ", describe("{'_type':'keyboard.keystroke','type':1,'keystroke':'F13','text':'secret\\n'}"));
        assertEquals("types secret", describe("{'_type':'keyboard.keystroke','type':'1','keystroke':'F13','text':'secret'}"));
        says("{'_type':'program.end-program','specific':'true','apps':['vault.exe']}", "vault.exe");
        says("{'_type':'discord.screen-share','mode':1,'processName':['', 'bank.exe']}", "bank.exe");
    }
}
