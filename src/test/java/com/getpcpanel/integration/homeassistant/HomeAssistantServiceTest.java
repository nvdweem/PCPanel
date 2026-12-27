package com.getpcpanel.integration.homeassistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServer;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class HomeAssistantServiceTest {
    private static HomeAssistantServer server(String id, boolean enabled) {
        return new HomeAssistantServer(id, id, "http://127.0.0.1:1", "token", enabled);
    }

    private static HomeAssistantService service(HomeAssistantServer... servers) {
        var save = new Save();
        save.setHomeAssistantServers(List.of(servers));
        var service = new HomeAssistantService();
        service.saveService = mock(SaveService.class);
        service.objectMapper = JsonMapper.builderWithJackson2Defaults().build();
        when(service.saveService.get()).thenReturn(save);
        return service;
    }

    @Test
    @DisplayName("a server that is off is not used")
    void offIsNotUsed() {
        var service = service(server("off", false));

        assertNull(service.resolve("off"));
        assertNull(service.resolve(null));
        assertFalse(service.isAnyConnected());
        assertFalse(service.serverStatuses().getFirst().enabled());
    }

    @Test
    @DisplayName("an action without a server uses the only one that is on")
    void onlyOneOn() {
        var client = service(server("off", false), server("on", true)).resolve(null);

        assertNotNull(client);
        assertEquals("on", client.getServer().id());
    }

    @Test
    @DisplayName("an action without a server stays with the first one when another is added")
    void addingAnotherKeepsTheFirst() {
        var client = service(server("z-first", true), server("a-added", true)).resolve("");

        assertNotNull(client);
        assertEquals("z-first", client.getServer().id());
    }

    @Test
    @DisplayName("a saved server that does not say whether it is on, is on; off is kept")
    void savedServers() throws Exception {
        var mapper = JsonMapper.builderWithJackson2Defaults().build();

        assertTrue(mapper.readValue("{\"id\":\"a\",\"name\":\"A\",\"url\":\"u\",\"token\":\"t\"}", HomeAssistantServer.class).enabled());
        assertEquals(server("a", false), mapper.readValue(mapper.writeValueAsString(server("a", false)), HomeAssistantServer.class));
    }
}
