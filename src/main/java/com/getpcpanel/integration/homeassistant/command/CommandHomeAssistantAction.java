package com.getpcpanel.integration.homeassistant.command;

import com.getpcpanel.integration.homeassistant.HaActionYaml;
import com.getpcpanel.integration.homeassistant.HomeAssistantStates;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.template.Templates;
import com.getpcpanel.util.CdiHelper;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.commands.command.ButtonAction;
import com.getpcpanel.commands.command.StateReadable;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.ToString;

/**
 * Button action that performs a Home Assistant action. The user pastes the action YAML (from HA's
 * Developer Tools → Actions); it is parsed and sent to the REST API as-is. Home Assistant Jinja
 * templates inside the YAML are preserved and rendered server-side by Home Assistant.
 * The button's light follows {@code readEntity}, else the entity a toggle switches.
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("homeassistant.action")
@CommandMeta(label = "Home Assistant — perform action", category = CommandCategory.integration, kinds = {CommandKind.button}, integration = "homeassistant", icon = "house", legacyIds = {"com.getpcpanel.homeassistant.command.CommandHomeAssistantAction"})
public class CommandHomeAssistantAction extends CommandHomeAssistant implements ButtonAction, StateReadable {
    private final String action;
    @Nullable private final String overlayText;
    /** The entity the button's light follows; blank for the one a toggle switches. */
    @Nullable private final String readEntity;
    @Getter(AccessLevel.NONE) @ToString.Exclude @Nullable private final String toggles;

    @JsonCreator
    public CommandHomeAssistantAction(
            @JsonProperty("server") @Nullable String server,
            @JsonProperty("action") String action,
            @JsonProperty("overlayText") @Nullable String overlayText,
            @JsonProperty("readEntity") @Nullable String readEntity) {
        super(server);
        this.action = action;
        this.overlayText = overlayText;
        this.readEntity = readEntity;
        toggles = HaActionYaml.toggledEntity(action);
    }

    @Override
    public void execute() {
        if (StringUtils.isBlank(action)) {
            return;
        }
        var yaml = HaActionYaml.filledIn(Templates.renderSegments(action, TemplateContext.current()));
        if (yaml == null) {
            service().refused();
            return;
        }
        service().callAction(server, yaml);
    }

    @Override
    @Nullable
    public Boolean readState(String serial, int control) {
        var entity = stateSource();
        var state = entity == null ? null : CdiHelper.getBean(HomeAssistantStates.class).state(server, entity);
        return state == null ? null : state.on();
    }

    @Override
    @Nullable
    public String stateSource() {
        return StringUtils.isBlank(readEntity) ? toggles : readEntity.strip();
    }

    @Override
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public @Nullable String getOverlayText() {
        return overlayText;
    }

    @Override
    public String buildLabel() {
        return "HA: " + StringUtils.substringBefore(StringUtils.defaultString(action).strip(), "\n");
    }
}
