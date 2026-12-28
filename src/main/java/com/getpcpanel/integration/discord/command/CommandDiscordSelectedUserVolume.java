package com.getpcpanel.integration.discord.command;

import java.util.Optional;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.VolumeMute;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.DisplayText;
import com.getpcpanel.commands.command.LevelReadable;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.integration.discord.DiscordSelection;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.util.CdiHelper;

import dev.niels.discord.model.DiscordVoiceUser;
import lombok.Getter;
import lombok.ToString;

/** How loud you hear the voice channel member this control has selected; a display on the control names them. */
@Getter
@ToString(callSuper = true)
@JsonTypeName("discord.selected-user-volume")
@CommandMeta(label = "Discord — selected member's volume", category = CommandCategory.integration, kinds = {CommandKind.dial}, integration = "discord", icon = "user")
public final class CommandDiscordSelectedUserVolume extends CommandDiscord implements DialAction, LevelReadable, DisplayText {
    /** What a display shows while nobody is in the channel. */
    public static final String NOBODY = "—";

    private final boolean clearMuteOnChange;
    private final boolean muteAtZero;
    @Nullable private final DialCommandParams dialParams;

    @JsonCreator
    public CommandDiscordSelectedUserVolume(@JsonProperty("clearMuteOnChange") boolean clearMuteOnChange,
            @JsonProperty("muteAtZero") boolean muteAtZero,
            @JsonProperty("dialParams") @Nullable DialCommandParams dialParams) {
        this.clearMuteOnChange = clearMuteOnChange;
        this.muteAtZero = muteAtZero;
        this.dialParams = dialParams;
    }

    public CommandDiscordSelectedUserVolume(boolean clearMuteOnChange, @Nullable DialCommandParams dialParams) {
        this(clearMuteOnChange, false, dialParams);
    }

    private static Optional<DiscordVoiceUser> selected(String serial, int control) {
        return CdiHelper.getBean(DiscordSelection.class).selected(serial, control);
    }

    @Override
    public void execute(DialActionParameters context) {
        var service = getDiscordService();
        if (!service.isAuthenticated()) {
            return;
        }
        var level = context.dial().getValue(this, 0, 1);
        selected(context.device(), TemplateContext.current().control())
                .ifPresent(user -> service.applyMemberVolume(user.id(), level, mute().mutedAt(level, context.initial())));
    }

    @Nullable
    @Override
    public Float readLevel() {
        var scope = TemplateContext.current();
        return scope.serial() == null ? null : readLevel(scope.serial(), scope.control());
    }

    @Nullable
    @Override
    public Float readLevel(String serial, int control) {
        return selected(serial, control).map(u -> u.volume() / 200f).orElse(null);
    }

    @Nullable
    @Override
    public Object levelTarget(String serial, int control) {
        return selected(serial, control).map(DiscordVoiceUser::id).orElse(null);
    }

    @Override
    public String displayText(String serial, int control) {
        return selected(serial, control).map(DiscordVoiceUser::displayName).orElse(NOBODY);
    }

    @Override
    public String buildLabel() {
        return "Selected member";
    }

    @Override
    public boolean unmutesOnChange() {
        return mute().unmutes();
    }

    private VolumeMute mute() {
        return VolumeMute.of(clearMuteOnChange, muteAtZero);
    }
}
