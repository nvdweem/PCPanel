package com.getpcpanel.integration.device.command;

import java.time.Duration;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DeviceAction;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.getpcpanel.integration.volume.overlay.VirtualDeviceOverlay;
import com.getpcpanel.template.TemplateContext;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

/** Shows a virtual device above the other windows, to be used with the mouse there, or hides it. */
@Getter
@ToString(callSuper = true)
@JsonTypeName("device.show-virtual")
@CommandMeta(label = "Show a virtual device", category = CommandCategory.system, kinds = { CommandKind.button }, icon = "sliders")
public class CommandShowVirtualDevice extends Command implements DeviceAction {
    private static final int HELD_SECONDS = 10;
    private static final int MOST_SECONDS = 600;
    private static final int USUAL_SIZE = 100;
    private static final int LEAST_SIZE = 40;
    private static final int MOST_SIZE = 200;

    /** Where it opens. */
    public enum Place {
        /** Around the mouse. */
        mouse,
        /** In the middle of the main screen. */
        middle,
        /** Where it was moved to last. */
        last
    }

    /** The virtual device; blank for the first one. */
    private final String device;
    private final Place place;
    /** How large it is, in percent of its usual size. */
    private final int size;
    private final boolean whileHeld;
    /** How long it stays after it was last used; 0 until the next press. */
    private final int seconds;

    @JsonCreator
    public CommandShowVirtualDevice(@JsonProperty("device") @Nullable String device, @JsonProperty("place") @Nullable Place place,
            @JsonProperty("size") @Nullable Integer size, @JsonProperty("whileHeld") boolean whileHeld, @JsonProperty("seconds") @Nullable Integer seconds) {
        this.device = StringUtils.defaultString(device);
        this.place = place == null ? Place.mouse : place;
        this.size = size == null ? USUAL_SIZE : Math.clamp(size, LEAST_SIZE, MOST_SIZE);
        this.whileHeld = whileHeld;
        this.seconds = seconds == null ? 0 : Math.clamp(seconds, 0, MOST_SECONDS);
    }

    @Override
    public void execute(DeviceActionParameters context) {
        // a held button that is up already leaves it for a moment, never until a press that would only show it again
        var visible = seconds > 0 ? Duration.ofSeconds(seconds) : whileHeld ? Duration.ofSeconds(HELD_SECONDS) : null;
        CdiHelper.getBean(VirtualDeviceOverlay.class).toggle(device, place, size / 100f, whileHeld, visible, context.device(), TemplateContext.current().control());
    }

    @Override
    public String buildLabel() {
        return "Virtual device";
    }
}
