package com.getpcpanel.integration.analogbands.command;

import com.getpcpanel.commands.command.Command;
import com.getpcpanel.commands.command.DialAction;
import java.util.List;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.integration.analogbands.AnalogBandColorService;
import com.getpcpanel.integration.analogbands.command.BandTransition;
import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.NestedCommands;
import com.getpcpanel.commands.PCPanelControlEvent;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Turns a single analog control (dial or slider) into a multi-position rotary switch. The control's
 * 0-255 travel is partitioned into ordered {@link AnalogBand}s; each band fires its own commands the
 * moment the control <em>enters</em> that band and can show its own LED feedback color.
 *
 * <p>Firing is edge-triggered on position change: moving from band 1 into band 2 runs band 2's
 * commands once, and continued movement <em>within</em> band 2 does nothing. Bands may leave gaps,
 * which act as dead zones between positions (entering a gap fires nothing and leaves the selected
 * position unchanged), giving a noisy reading natural hysteresis. The current position is tracked on
 * this in-memory instance and is not persisted.
 *
 * <p>On a control that sends steps (a jog wheel) the bands' ranges do not apply: the switch starts at the first position
 * and each step goes to the next or the previous one, stopping at the first and the last unless {@link #wrap} goes round.
 *
 * <p>Each band's commands run through the normal {@link PCPanelControlEvent} machinery, so a band can
 * hold any command(s) — most usefully a {@link CommandProfile}, which makes one dial select between
 * many profiles.
 */
@Getter
@Log4j2
@ToString(callSuper = true)
@JsonTypeName("analogbands.ranges")
@CommandMeta(label = "Stepped switch", category = CommandCategory.system, kinds = {CommandKind.dial}, icon = "stairs-arrow-up-right", legacyIds = {"com.getpcpanel.commands.command.CommandAnalogBands"})
public class CommandAnalogBands extends Command implements DialAction, NestedCommands {
    private static final int MAX_RAW = 255;

    private final List<AnalogBand> bands;
    /** On a control that sends steps: after the last position comes the first, and before the first the last. */
    private final boolean wrap;

    /** The band the control currently rests on, or -1 before the first reading / while in a gap with no prior position.
     *  volatile: written by advance() on the command-handler thread, read by getCurrentColor() from CDI observer
     *  threads (profile-switch / lighting-edit refresh); a single int needs only visibility, not atomicity. */
    @JsonIgnore private volatile int currentBand = -1;

    @JsonCreator
    public CommandAnalogBands(@Nullable @JsonProperty("bands") List<AnalogBand> bands, @Nullable @JsonProperty("wrap") Boolean wrap) {
        this.bands = bands == null ? List.of() : List.copyOf(bands);
        this.wrap = Boolean.TRUE.equals(wrap);
    }

    public CommandAnalogBands(@Nullable List<AnalogBand> bands) {
        this(bands, null);
    }

    @Override
    public List<Commands> nestedCommands() {
        return StreamEx.of(bands).map(AnalogBand::commands).nonNull().toList();
    }

    @Override
    public void execute(DialActionParameters context) {
        var ticks = context.dial().ticks();
        var transition = ticks != null ? step(ticks) : advance(context.dial().value(), context.initial());
        if (transition.changed()) {
            // The selected position moved: refresh the per-position LED feedback for this device.
            CdiHelper.getBean(AnalogBandColorService.class).refresh(context.device());
        }
        if (transition.fire()) {
            var commands = bands.get(transition.band()).commands();
            // Built and run inline (never goes through the dispatcher map), so the source is only for
            // consistency — this is the per-position action of a stepped dial/slider.
            new PCPanelControlEvent(context.device(), 0, commands, false, context.dial(), PCPanelControlEvent.Source.DIAL).buildRunnable().run();
        }
    }

    /**
     * Feeds a raw 0-255 reading and updates the selected position. Returns the resulting position,
     * whether the selected position changed, and whether the entered band's commands should fire (a
     * fresh, non-empty band reached by an actual movement — not the initial sync on connect).
     * Free of side effects (beyond advancing the selected position), so it is also the unit-test seam.
     */
    public BandTransition advance(int raw, boolean initial) {
        var band = bandIndexFor(raw);
        if (band == -1 || band == currentBand) {
            // In a gap, or still resting on the same position: nothing changes.
            return new BandTransition(currentBand, false, false);
        }
        currentBand = band;
        var fire = !initial && Commands.hasCommands(bands.get(band).commands());
        return new BandTransition(band, true, fire);
    }

    /** Moves {@code ticks} positions from the current one (the first before any step), as {@link #advance} reports it. */
    public BandTransition step(int ticks) {
        if (bands.isEmpty() || ticks == 0) {
            return new BandTransition(currentBand, false, false);
        }
        var from = Math.max(currentBand, 0);
        var to = wrap ? Math.floorMod(from + ticks, bands.size()) : Math.clamp(from + ticks, 0, bands.size() - 1);
        if (to == currentBand) {
            return new BandTransition(currentBand, false, false);
        }
        currentBand = to;
        return new BandTransition(to, true, to != from && Commands.hasCommands(bands.get(to).commands()));
    }

    // (BandTransition lives in the analogbands package so it stays out of the generated TS contract.)

    /** Index of the band whose range contains the given raw 0-255 value, or -1 when it falls in a gap. */
    int bandIndexFor(int raw) {
        var pct = raw * 100.0 / MAX_RAW;
        for (var i = 0; i < bands.size(); i++) {
            if (bands.get(i).contains(pct)) {
                return i;
            }
        }
        return -1;
    }

    /** The LED feedback color of the currently selected position, or null when none is set / selected. */
    @JsonIgnore
    public @Nullable String getCurrentColor() {
        return currentBand >= 0 && currentBand < bands.size() ? bands.get(currentBand).color() : null;
    }

    @Override
    @Nullable
    public DialCommandParams getDialParams() {
        // Bands map the raw travel to positions directly; the trim/move/invert mapping does not apply.
        return null;
    }

    @Override
    public boolean hasOverlay() {
        return false;
    }

    @Override
    public String buildLabel() {
        return bands.size() + (bands.size() == 1 ? " position" : " positions");
    }
}
