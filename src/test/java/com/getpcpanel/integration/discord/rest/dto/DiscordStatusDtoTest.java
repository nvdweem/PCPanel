package com.getpcpanel.integration.discord.rest.dto;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.discord.DiscordService;
import com.getpcpanel.integration.discord.dto.DiscordSettings;

class DiscordStatusDtoTest {
    @Test
    void isOnAsSoonAsItIsSwitchedOnSoTheUiCanSayWhatIsLeftToSetUp() {
        assertTrue(status(new DiscordSettings(true, null, null, null)).enabled());
        assertFalse(status(DiscordSettings.DEFAULT).enabled());
        assertFalse(status(new DiscordSettings(false, "id", "secret", null)).enabled());
    }

    private static DiscordStatusDto status(DiscordSettings settings) {
        var service = mock(DiscordService.class);
        when(service.settings()).thenReturn(settings);
        return DiscordStatusDto.from(service);
    }
}
