package com.getpcpanel.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentMap;

import org.junit.jupiter.api.Test;

import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.OutputSetting;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** The feedback thread reads a profile's outputs and banks while the UI writes them. */
class ProfileConcurrentMapsTest {
    @Test
    void outputsAndBanksStaySafeToReadWhileWritten() throws Exception {
        var read = JsonMapper.builderWithJackson2Defaults().build().readValue("""
                {"name": "A", "outputData": {"3": {"text": "hi"}}, "banks": {"3": {"firstName": "One"}}}""", Profile.class);

        assertInstanceOf(ConcurrentMap.class, read.getOutputData());
        assertInstanceOf(ConcurrentMap.class, read.getBanks());
        assertEquals("hi", read.getOutputData().get(3).getText());

        var set = new HashMap<Integer, OutputSetting>();
        set.put(1, new OutputSetting());
        set.put(2, null);
        read.setOutputData(set);
        read.setBanks(Map.of(4, new ControlBanks()));
        assertInstanceOf(ConcurrentMap.class, read.getOutputData());
        assertEquals(1, read.getOutputData().size(), "an empty entry is left out");
        assertInstanceOf(ConcurrentMap.class, read.getBanks());
    }
}
