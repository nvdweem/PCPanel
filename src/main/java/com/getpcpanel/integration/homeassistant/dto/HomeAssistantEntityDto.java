package com.getpcpanel.integration.homeassistant.dto;

/** An entity of a Home Assistant server, for the action editor's lists: its id, such as {@code switch.desk}, and the name people gave it. */
public record HomeAssistantEntityDto(String id, String name) {
}
