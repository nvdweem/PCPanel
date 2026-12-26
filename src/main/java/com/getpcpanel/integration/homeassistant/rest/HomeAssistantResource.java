package com.getpcpanel.integration.homeassistant.rest;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.homeassistant.HomeAssistantService;
import com.getpcpanel.integration.homeassistant.HomeAssistantStates;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantEntityDto;
import com.getpcpanel.integration.homeassistant.dto.HomeAssistantServerStatus;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import one.util.streamex.EntryStream;

/**
 * What the UI asks about Home Assistant: the servers with their connection status, for the action editor's server
 * picker and the settings status dot, and the entities a button's light can follow. The server settings themselves are
 * edited through the shared {@code /api/settings} endpoint; actions are authored as pasted YAML (HA's own Developer
 * Tools → Actions page builds those).
 */
@Path("/api/homeassistant")
@ApplicationScoped
@Produces(MediaType.APPLICATION_JSON)
public class HomeAssistantResource {
    private static final long ENTITIES_WAIT_MS = 4_000;

    @Inject HomeAssistantService haService;
    @Inject HomeAssistantStates states;

    @GET
    @Path("/servers")
    public List<HomeAssistantServerStatus> servers() {
        return haService.serverStatuses();
    }

    /** The entities of a server by name; a blank server is the first one that is on. */
    @GET
    @Path("/entities")
    public List<HomeAssistantEntityDto> entities(@QueryParam("server") @Nullable String server) {
        return EntryStream.of(states.awaitEntities(StringUtils.trimToNull(server), ENTITIES_WAIT_MS))
                          .mapKeyValue(HomeAssistantEntityDto::new)
                          .sortedBy(e -> e.name().toLowerCase(Locale.ROOT))
                          .toList();
    }

    @GET
    @Path("/status")
    public Map<String, Boolean> status() {
        return Map.of("connected", haService.isAnyConnected());
    }
}
