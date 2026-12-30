package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.profile.setup.dto.CopiedLook;

import tools.jackson.databind.ObjectMapper;

class LookClipboardResourceTest {
    private static final ObjectMapper MAPPER = AppLikeMapper.build();

    @Test
    void whatIsCopiedComesBackWhole() {
        var clipboard = new LookClipboardResource();
        assertEquals(CopiedLook.NONE, clipboard.read());

        var sent = MAPPER.readValue("""
                {"kind":"color","lines":[{"id":"a","trigger":"CONDITION","color":"#112233","effect":"PULSE","condition":"muted"}]}""", CopiedLook.class);
        clipboard.copy(sent);

        assertEquals(sent, MAPPER.readValue(MAPPER.writeValueAsString(clipboard.read()), CopiedLook.class));
        assertEquals("muted", clipboard.read().lines().getFirst().condition());
    }
}
