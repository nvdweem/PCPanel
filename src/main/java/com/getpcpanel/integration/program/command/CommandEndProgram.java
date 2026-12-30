package com.getpcpanel.integration.program.command;

import java.util.List;

import javax.annotation.Nullable;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.ButtonAction;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.util.CdiHelper;
import com.getpcpanel.integration.program.IPlatformCommand;

import lombok.Getter;
import lombok.ToString;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/** Button action that ends the apps in {@link #apps}, or without {@link #specific} the app the user is working in. */
@Getter
@Log4j2
@ToString(callSuper = true)
@JsonTypeName("program.end-program")
@CommandMeta(label = "End program", category = CommandCategory.system, kinds = {CommandKind.button}, icon = "circle-x", legacyIds = {"com.getpcpanel.commands.command.CommandEndProgram"})
public class CommandEndProgram extends Command implements ButtonAction {
    private final boolean specific;
    /** The programs to end, by executable name. */
    private final List<String> apps;

    /** @param name the one program of a save without {@code apps} */
    @JsonCreator
    public CommandEndProgram(@JsonProperty("specific") boolean specific, @JsonProperty("name") @Nullable String name, @JsonProperty("apps") @Nullable List<String> apps) {
        this.specific = specific;
        this.apps = StreamEx.of(CollectionUtils.isEmpty(apps) ? StreamEx.ofNullable(name).toList() : apps).filter(StringUtils::isNotBlank).toList();
    }

    @Override
    public void execute() {
        execute(CdiHelper.getBean(IPlatformCommand.class));
    }

    void execute(IPlatformCommand platform) {
        if (specific) {
            apps.forEach(platform::kill);
        } else {
            platform.kill(IPlatformCommand.FOCUS);
        }
    }

    @Override
    public String buildLabel() {
        return specific ? String.join(", ", apps) : "Focus";
    }
}
