package com.getpcpanel.integration.wavelink.command;

import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.commands.command.ButtonAction;

import lombok.Getter;
import lombok.ToString;
import lombok.extern.log4j.Log4j2;

@Getter
@Log4j2
@ToString(callSuper = true)
@JsonTypeName("wavelink.main-output")
@CommandMeta(label = "Wave Link — main output", category = CommandCategory.integration, kinds = {CommandKind.button}, integration = "wavelink", icon = "monitor-speaker", legacyIds = {"com.getpcpanel.wavelink.command.CommandWaveLinkMainOutput"})
public final class CommandWaveLinkMainOutput extends CommandWaveLink implements ButtonAction {
    @Nullable private final String id;
    @Nullable private final String name;

    @JsonCreator
    public CommandWaveLinkMainOutput(
            @JsonProperty("id") @Nullable String id,
            @JsonProperty("name") @Nullable String name) {
        this.id = id;
        this.name = name;
    }

    @Override
    public String buildLabel() {
        return "Set main output to " + name;
    }

    @Override
    public void execute() {
        var service = getWaveLinkService();
        if (!service.isReady()) {
            log.warn("Not sending command, Wave Link is not ready (connected={}, handshake completed={})", service.isConnected(), service.isInitialized());
            return;
        }
        if (StringUtils.isBlank(id)) {
            log.warn("No id specified");
            return;
        }

        service.setMainOutput(id);
    }
}
