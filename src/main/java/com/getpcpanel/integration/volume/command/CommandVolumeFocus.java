package com.getpcpanel.integration.volume.command;

import java.io.File;
import org.apache.commons.lang3.StringUtils;
import javax.annotation.Nullable;

import com.getpcpanel.commands.VolumeMute;
import com.getpcpanel.commands.command.DialAction;
import com.getpcpanel.commands.command.FocusDependent;
import com.getpcpanel.commands.command.LevelReadable;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.integration.volume.VolumeCoordinatorService;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

@Getter
@ToString(callSuper = true)
@JsonTypeName("volume.focus")
@CommandMeta(label = "Focused-app volume", category = CommandCategory.audio, kinds = {CommandKind.dial}, icon = "focus", legacyIds = {"com.getpcpanel.commands.command.CommandVolumeFocus"})
public class CommandVolumeFocus extends CommandVolume implements DialAction, LevelReadable, FocusDependent {
    private final boolean unMuteOnVolumeChange;
    private final boolean muteAtZero;
    private final DialCommandParams dialParams;

    @JsonCreator
    public CommandVolumeFocus(
            @JsonProperty("unMuteOnVolumeChange") boolean unMuteOnVolumeChange,
            @JsonProperty("muteAtZero") boolean muteAtZero,
            @JsonProperty("dialParams") DialCommandParams dialParams) {
        this.unMuteOnVolumeChange = unMuteOnVolumeChange;
        this.muteAtZero = muteAtZero;
        this.dialParams = dialParams;
    }

    public CommandVolumeFocus(DialCommandParams dialParams) {
        this(false, false, dialParams);
    }

    @Override
    public void execute(DialActionParameters context) {
        var level = context.dial().getValue(this, 0, 1);
        CdiHelper.getBean(VolumeCoordinatorService.class).setFocusVolume(level, context.device(), mute().mutedAt(level, context.initial()));
    }

    @Override
    public boolean unmutesOnChange() {
        return mute().unmutes();
    }

    private VolumeMute mute() {
        return VolumeMute.of(unMuteOnVolumeChange, muteAtZero);
    }

    /** The focused app's volume, so "no volume jumps" waits when focus moves to an app at another level. */
    @Override
    @Nullable
    public Float readLevel() {
        return CdiHelper.getBean(VolumeCoordinatorService.class).focusLevel();
    }

    /** The focused app: when focus moves on, the dial meets a level it never set. */
    @Override
    @Nullable
    public Object levelTarget() {
        return CdiHelper.getBean(VolumeCoordinatorService.class).focusApplication();
    }

    @Override
    public String buildLabel() {
        var app = getSndCtrl().getFocusApplication();
        return app == null ? "" : StringUtils.removeEndIgnoreCase(new File(app).getName(), ".exe");
    }
}

