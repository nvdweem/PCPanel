package com.getpcpanel.integration.program.command;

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

@Getter
@Log4j2
@ToString(callSuper = true)
@JsonTypeName("program.end-program")
@CommandMeta(label = "End program", category = CommandCategory.system, kinds = {CommandKind.button}, icon = "circle-x", legacyIds = {"com.getpcpanel.commands.command.CommandEndProgram"})
public class CommandEndProgram extends Command implements ButtonAction {
    private static final Runtime rt = Runtime.getRuntime();
    private final boolean specific;
    private final String name;

    @JsonCreator
    public CommandEndProgram(@JsonProperty("specific") boolean specific, @JsonProperty("name") String name) {
        this.specific = specific;
        this.name = name;
    }

    @Override
    public void execute() {
        CdiHelper.getBean(IPlatformCommand.class).kill(specific ? name : IPlatformCommand.FOCUS);
    }

    @Override
    public String buildLabel() {
        return specific ? name : "Focus";
    }
}
