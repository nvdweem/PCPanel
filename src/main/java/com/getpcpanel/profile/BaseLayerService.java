package com.getpcpanel.profile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Function;

import javax.annotation.Nullable;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.KnobSetting;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.profile.dto.LightingConfig.LightingMode;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig;
import com.getpcpanel.profile.dto.SingleKnobLightingConfig.SINGLE_KNOB_MODE;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig;
import com.getpcpanel.profile.dto.SingleLogoLightingConfig.SINGLE_LOGO_MODE;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLabelLightingConfig.SINGLE_SLIDER_LABEL_MODE;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig;
import com.getpcpanel.profile.dto.SingleSliderLightingConfig.SINGLE_SLIDER_MODE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;
import one.util.streamex.StreamEx;

/**
 * Resolves a control's effective configuration against the device's "base layer" — the profile flagged
 * {@link Profile#isBaseLayer()}. The base layer fills in for whatever the active profile leaves blank:
 *
 * <ul>
 *   <li><b>Commands</b> — a control with no command in the active profile falls back to the base layer's
 *       command for that control (works regardless of either profile's lighting mode).</li>
 *   <li><b>Knob settings</b> — a dial's trims, response curve, overlay icon and overlay name come from the
 *       profile that supplies its command, so a dial running the base layer's command uses the settings
 *       configured alongside it.</li>
 *   <li><b>Lighting</b> — in per-control (CUSTOM) mode, any control whose active per-control lighting is
 *       {@code NONE} (off) falls back to the base layer's per-control lighting, mute-override color
 *       included. Global lighting modes have no per-control "off" to fill, so they pass through.</li>
 * </ul>
 *
 * The active profile always wins where it is configured; the base layer never overrides it. The instance
 * methods resolve the base layer from persistence; the static helpers hold the merge logic.
 */
@Log4j2
@ApplicationScoped
public class BaseLayerService {
    @Inject
    public SaveService saveService;
    @Inject
    public BankService banks;

    /** The device's base-layer profile, if one is flagged. */
    public Optional<Profile> baseLayer(String serial) {
        if (saveService == null) {
            return Optional.empty();
        }
        var save = saveService.get();
        if (save == null) {
            return Optional.empty();
        }
        var device = save.getDevices().get(serial);
        if (device == null) {
            return Optional.empty();
        }
        return StreamEx.of(device.getProfiles()).findFirst(Profile::isBaseLayer);
    }

    /** The base layer to use as a fallback for {@code active} — the flagged one, unless it IS active. */
    private @Nullable Profile fallbackFor(String serial, Profile active) {
        return baseLayer(serial).filter(b -> b != active).orElse(null);
    }

    // ── instance API (resolves the base layer from persistence) ──────────────────
    /** The control's dial actions in the profile's active bank, else in the base layer's. */
    @Nullable
    public Commands effectiveDial(String serial, Profile active, int knob) {
        return resolve(serial, active, knob, Bank::getDialData, Profile::getDialData);
    }

    /** The control's single press in the profile's active bank, else in the base layer's. */
    public Commands effectiveButton(String serial, Profile active, int button) {
        var commands = resolve(serial, active, button, Bank::getButtonData, Profile::getButtonData);
        return commands == null ? Commands.EMPTY : commands;
    }

    @Nullable
    public Commands effectiveDblButton(String serial, Profile active, int button) {
        return resolve(serial, active, button, Bank::getDblButtonData, Profile::getDblButtonData);
    }

    @Nullable
    public Commands effectiveReleaseButton(String serial, Profile active, int button) {
        return resolve(serial, active, button, Bank::getReleaseButtonData, Profile::getReleaseButtonData);
    }

    @Nullable
    public Commands effectiveHoldButton(String serial, Profile active, int button) {
        return resolve(serial, active, button, Bank::getHoldButtonData, Profile::getHoldButtonData);
    }

    /**
     * A slot of a control: the profile's actions in its active bank (the control's first bank when it lacks the active
     * one); when that is empty, the base layer's actions for the control in the same bank.
     */
    @Nullable
    private Commands resolve(String serial, Profile active, int control, Function<Bank, Commands> inBank, Function<Profile, Map<Integer, Commands>> own) {
        var name = activeBankName(serial, active);
        var commands = slot(active, control, name, inBank, own);
        var base = Commands.hasCommands(commands) ? null : fallbackFor(serial, active);
        if (base == null) {
            return commands;
        }
        var fallback = slot(base, control, name, inBank, own);
        return Commands.hasCommands(fallback) ? fallback : commands;
    }

    @Nullable
    private static Commands slot(Profile profile, int control, @Nullable String bank, Function<Bank, Commands> inBank, Function<Profile, Map<Integer, Commands>> own) {
        var banks = profile.getBanks().get(control);
        var index = ProfileBanks.indexOf(banks, bank);
        return index > 0 ? inBank.apply(banks.getBanks().get(index - 1)) : own.apply(profile).get(control);
    }

    /**
     * Whether {@code commands} are the press actions of {@code button} in any of its banks: a press that switched the
     * bank ran the actions of the bank it left.
     */
    public boolean isPress(String serial, Profile active, int button, @Nullable Commands commands) {
        if (commands == null) {
            return false;
        }
        for (var profile : StreamEx.of(active, fallbackFor(serial, active)).nonNull()) {
            if (commands == profile.getButtonData().get(button)) {
                return true;
            }
            var banks = profile.getBanks().get(button);
            if (banks != null && banks.getBanks().stream().anyMatch(b -> b != null && b.getButtonData() == commands)) {
                return true;
            }
        }
        return false;
    }

    /** The banks the control runs: the active profile's, else the base layer's; null when it has none. */
    @Nullable
    public ControlBanks controlBanks(String serial, Profile active, int control) {
        var own = active.getBanks().get(control);
        if (ProfileBanks.hasBanks(own)) {
            return own;
        }
        var base = fallbackFor(serial, active);
        var inherited = base == null ? null : base.getBanks().get(control);
        return ProfileBanks.hasBanks(inherited) ? inherited : null;
    }

    /** The profile's banks in order, then those only the base layer has. */
    public List<String> bankOrder(String serial, Profile active) {
        return ProfileBanks.order(active, fallbackFor(serial, active));
    }

    /** The name of the profile's active bank: the one last selected, else its first; null when it has no banks. */
    @Nullable
    public String activeBankName(String serial, Profile active) {
        var order = bankOrder(serial, active);
        if (order.isEmpty()) {
            return null;
        }
        var chosen = banks == null ? null : banks.active(serial, active.getName());
        return chosen == null ? order.getFirst() : order.stream().filter(chosen::equalsIgnoreCase).findFirst().orElse(order.getFirst());
    }

    /** The index of the bank the control runs, 0 for its first one (its own actions). */
    public int activeBank(String serial, Profile active, int control) {
        return Math.max(0, ProfileBanks.indexOf(controlBanks(serial, active, control), activeBankName(serial, active)));
    }

    /** The name of the bank the control runs, or null when the control has no banks. */
    @Nullable
    public String activeBankName(String serial, Profile active, int control) {
        var cb = controlBanks(serial, active, control);
        return cb == null ? null : ProfileBanks.name(cb, activeBank(serial, active, control));
    }

    /**
     * Puts {@code commands} in place of the dial actions of the bank the control runs, when that is a further bank of
     * the profile's own; false otherwise, and the caller writes the control's own actions as usual.
     */
    public boolean setActiveBankDial(String serial, Profile active, int control, Commands commands) {
        var banks = active.getBanks().get(control);
        var index = ProfileBanks.indexOf(banks, activeBankName(serial, active));
        if (index <= 0) {
            return false;
        }
        banks.getBanks().get(index - 1).setDialData(commands);
        return true;
    }

    /** The controls with banks: the active profile's and the base layer's. */
    public SortedSet<Integer> bankedControls(String serial, Profile active) {
        var banked = new TreeSet<>(active.getBanks().keySet());
        var base = fallbackFor(serial, active);
        if (base != null) {
            banked.addAll(base.getBanks().keySet());
        }
        return banked;
    }

    /** A dial's settings come from the profile whose actions it runs. */
    public KnobSetting effectiveKnobSetting(String serial, Profile active, int knob) {
        var base = fallbackFor(serial, active);
        var name = activeBankName(serial, active);
        if (base == null || Commands.hasCommands(slot(active, knob, name, Bank::getDialData, Profile::getDialData))
                || !Commands.hasCommands(slot(base, knob, name, Bank::getDialData, Profile::getDialData))) {
            return active.getKnobSettings(knob);
        }
        return base.getKnobSettings(knob);
    }

    public Map<Integer, Commands> effectiveDialData(String serial, Profile active) {
        var data = effectiveDialData(active, fallbackFor(serial, active));
        for (var control : bankedControls(serial, active)) {
            var commands = effectiveDial(serial, active, control);
            if (commands == null) {
                data.remove(control);
            } else {
                data.put(control, commands);
            }
        }
        return data;
    }

    /**
     * The lighting to actually display/send: the active config with every {@code NONE} per-control slot
     * filled from the base layer. Merging the base into its own config is a no-op, so the active profile
     * needn't be excluded here.
     */
    public LightingConfig effectiveLighting(String serial, @Nullable LightingConfig active) {
        return mergeLighting(active, baseLayer(serial).map(Profile::lightingConfig).orElse(null));
    }

    // ── static merge logic (no persistence; the unit-test seam) ──────────────────
    @Nullable
    static Commands effectiveDial(Profile active, @Nullable Profile base, int knob) {
        var own = active.getDialData(knob);
        if (Commands.hasCommands(own) || base == null) {
            return own;
        }
        var fallback = base.getDialData(knob);
        return Commands.hasCommands(fallback) ? fallback : own;
    }

    static KnobSetting effectiveKnobSetting(Profile active, @Nullable Profile base, int knob) {
        if (base == null || Commands.hasCommands(active.getDialData(knob)) || !Commands.hasCommands(base.getDialData(knob))) {
            return active.getKnobSettings(knob);
        }
        return base.getKnobSettings(knob);
    }

    static Commands effectiveButton(Profile active, @Nullable Profile base, int button) {
        var own = active.getButtonData(button);
        if (Commands.hasCommands(own) || base == null) {
            return own;
        }
        var fallback = base.getButtonData(button);
        return Commands.hasCommands(fallback) ? fallback : own;
    }

    @Nullable
    static Commands effectiveDblButton(Profile active, @Nullable Profile base, int button) {
        var own = active.getDblButtonData(button);
        if (Commands.hasCommands(own) || base == null) {
            return own;
        }
        var fallback = base.getDblButtonData(button);
        return Commands.hasCommands(fallback) ? fallback : own;
    }

    @Nullable
    static Commands effectiveReleaseButton(Profile active, @Nullable Profile base, int button) {
        var own = active.getReleaseButtonData(button);
        if (Commands.hasCommands(own) || base == null) {
            return own;
        }
        var fallback = base.getReleaseButtonData(button);
        return Commands.hasCommands(fallback) ? fallback : own;
    }

    @Nullable
    static Commands effectiveHoldButton(Profile active, @Nullable Profile base, int button) {
        var own = active.getHoldButtonData(button);
        if (Commands.hasCommands(own) || base == null) {
            return own;
        }
        var fallback = base.getHoldButtonData(button);
        return Commands.hasCommands(fallback) ? fallback : own;
    }

    /** Active dial assignments with the base layer merged underneath (active wins per control). */
    static Map<Integer, Commands> effectiveDialData(Profile active, @Nullable Profile base) {
        if (base == null) {
            // Defensive copy: both branches must return a caller-owned map. Returning the Profile's live
            // backing map here would let a mutating caller corrupt the persisted profile's dialData.
            return new LinkedHashMap<>(active.getDialData());
        }
        var merged = new LinkedHashMap<>(base.getDialData());
        active.getDialData().forEach((k, v) -> {
            if (Commands.hasCommands(v)) {
                merged.put(k, v);
            }
        });
        return merged;
    }

    /**
     * Fills every {@code NONE} per-control slot of {@code active} from {@code base}. Only meaningful in
     * CUSTOM mode; other modes (and the no-base case) are returned unchanged. The result shares the base
     * layer's per-control config objects, which every consumer treats as read-only.
     */
    static LightingConfig mergeLighting(@Nullable LightingConfig active, @Nullable LightingConfig base) {
        if (active == null || base == null || active.lightingMode() != LightingMode.CUSTOM) {
            return active;
        }
        var merged = active.deepCopy();
        fillKnobs(merged.knobConfigs(), base.knobConfigs());
        fillSliders(merged.sliderConfigs(), base.sliderConfigs());
        fillLabels(merged.sliderLabelConfigs(), base.sliderLabelConfigs());
        if (isNone(merged.logoConfig()) && !isNone(base.logoConfig())) {
            return merged.toBuilder().logoConfig(base.logoConfig()).build();
        }
        return merged;
    }

    private static void fillKnobs(SingleKnobLightingConfig[] target, SingleKnobLightingConfig[] base) {
        for (var i = 0; i < target.length && i < base.length; i++) {
            if (isNone(target[i]) && !isNone(base[i])) {
                target[i] = base[i];
            }
        }
    }

    private static void fillSliders(SingleSliderLightingConfig[] target, SingleSliderLightingConfig[] base) {
        for (var i = 0; i < target.length && i < base.length; i++) {
            if (isNone(target[i]) && !isNone(base[i])) {
                target[i] = base[i];
            }
        }
    }

    private static void fillLabels(SingleSliderLabelLightingConfig[] target, SingleSliderLabelLightingConfig[] base) {
        for (var i = 0; i < target.length && i < base.length; i++) {
            if (isNone(target[i]) && !isNone(base[i])) {
                target[i] = base[i];
            }
        }
    }

    private static boolean isNone(@Nullable SingleKnobLightingConfig c) {
        return c == null || c.getMode() == null || c.getMode() == SINGLE_KNOB_MODE.NONE;
    }

    private static boolean isNone(@Nullable SingleSliderLightingConfig c) {
        return c == null || c.getMode() == null || c.getMode() == SINGLE_SLIDER_MODE.NONE;
    }

    private static boolean isNone(@Nullable SingleSliderLabelLightingConfig c) {
        return c == null || c.getMode() == null || c.getMode() == SINGLE_SLIDER_LABEL_MODE.NONE;
    }

    private static boolean isNone(@Nullable SingleLogoLightingConfig c) {
        return c == null || c.getMode() == null || c.getMode() == SINGLE_LOGO_MODE.NONE;
    }
}
