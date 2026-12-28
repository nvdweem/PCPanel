package com.getpcpanel.integration.discord.command;

import one.util.streamex.StreamEx;
import dev.niels.discord.model.DiscordVoiceUser;
import dev.niels.discord.model.DiscordVoiceSettings;
import com.getpcpanel.commands.VolumeMute;
import com.getpcpanel.util.CdiHelper;
import com.getpcpanel.integration.discord.DiscordService;
import com.getpcpanel.commands.command.LevelReadable;
import java.util.function.Function;
import java.util.Collection;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.commands.command.DialAction;

import lombok.Getter;
import lombok.ToString;
import lombok.extern.log4j.Log4j2;

/**
 * Volume in Discord, with a dial. {@code target} is {@link #MIC} (your mic input), {@link #OUTPUT} (how
 * loud you hear everyone), or another member's username (how loud you hear them). {@code clearMuteOnChange}
 * also clears the matching mute/deafen when the dial moves: unmute for mic, undeafen for output, locally
 * unmute that user.
 */
@Getter
@Log4j2
@ToString(callSuper = true)
@JsonTypeName("discord.volume")
@CommandMeta(label = "Discord — volume", category = CommandCategory.integration, kinds = {CommandKind.dial}, integration = "discord", icon = "headphones", legacyIds = {"com.getpcpanel.discord.command.CommandDiscordVolume"})
public final class CommandDiscordVolume extends CommandDiscord implements DialAction, LevelReadable {
    public static final String MIC = "mic";
    public static final String OUTPUT = "output";

    @Nullable private final String target;
    private final boolean clearMuteOnChange;
    private final boolean muteAtZero;
    @Nullable private final DialCommandParams dialParams;

    @JsonCreator
    public CommandDiscordVolume(
            @JsonProperty("target") @Nullable String target,
            @JsonProperty("clearMuteOnChange") boolean clearMuteOnChange,
            @JsonProperty("muteAtZero") boolean muteAtZero,
            @JsonProperty("dialParams") @Nullable DialCommandParams dialParams) {
        this.target = target;
        this.clearMuteOnChange = clearMuteOnChange;
        this.muteAtZero = muteAtZero;
        this.dialParams = dialParams;
    }

    public CommandDiscordVolume(@Nullable String target, boolean clearMuteOnChange, @Nullable DialCommandParams dialParams) {
        this(target, clearMuteOnChange, false, dialParams);
    }

    private boolean isMic() {
        return StringUtils.isBlank(target) || MIC.equals(target);
    }

    @Override
    public String buildLabel() {
        return isMic() ? "Mic" : OUTPUT.equals(target) ? "Output" : StringUtils.defaultString(target);
    }

    @Nullable
    @Override
    public Float readLevel() {
        return readLevel(target);
    }

    /** The level of a Discord volume {@code target} as a dial sets it, or null while Discord is not connected. */
    @Nullable
    static Float readLevel(@Nullable String target) {
        var service = CdiHelper.getBean(DiscordService.class);
        if (!service.isAuthenticated()) {
            return null;
        }
        return levelOf(target, service.getVoiceSettings(), service.getVoiceUsers(), service::resolveUserId);
    }

    /** Mic is Discord's 0–100 input volume, output and a user its 0–200 volumes, each as the 0..1 a dial sets. */
    @Nullable
    static Float levelOf(@Nullable String target, DiscordVoiceSettings settings, Collection<DiscordVoiceUser> users,
            Function<String, String> resolveUserId) {
        if (StringUtils.isBlank(target) || MIC.equals(target)) {
            return settings.inputVolume() == null ? null : settings.inputVolume() / 100f;
        }
        if (OUTPUT.equals(target)) {
            return settings.outputVolume() == null ? null : settings.outputVolume() / 200f;
        }
        var id = resolveUserId.apply(target);
        return id == null ? null : StreamEx.of(users).findFirst(u -> id.equals(u.id())).map(u -> u.volume() / 200f).orElse(null);
    }

    @Override
    public void execute(DialActionParameters context) {
        var service = getDiscordService();
        if (!service.isAuthenticated()) {
            log.warn("Not sending command, Discord not connected/authenticated");
            return;
        }
        var fraction = context.dial().getValue(this, 0, 1);
        var muted = mute().mutedAt(fraction, context.initial());
        if (isMic()) {
            service.applyInputVolume(fraction, muted);
        } else if (OUTPUT.equals(target)) {
            service.applyOutputVolume(fraction, muted);
        } else {
            service.applyUserVolume(target, fraction, muted);
        }
    }

    @Override
    public boolean unmutesOnChange() {
        return mute().unmutes();
    }

    private VolumeMute mute() {
        return VolumeMute.of(clearMuteOnChange, muteAtZero);
    }
}
