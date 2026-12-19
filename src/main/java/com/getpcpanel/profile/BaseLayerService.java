package com.getpcpanel.profile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.stream.Collectors;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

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
    /** The control's dial actions: those of its active bank. */
    @Nullable
    public Commands effectiveDial(String serial, Profile active, int knob) {
        var bank = activeBankEntry(serial, active, knob);
        if (bank != null) {
            return bank.getDialData() == null ? Commands.EMPTY : bank.getDialData();
        }
        return effectiveDial(active, fallbackFor(serial, active), knob);
    }

    /** The control's press actions: those of its active bank when the bank has its own. */
    public Commands effectiveButton(String serial, Profile active, int button) {
        var bank = activeBankEntry(serial, active, button);
        if (bank != null && bank.getButtonData() != null) {
            return bank.getButtonData();
        }
        return effectiveButton(active, fallbackFor(serial, active), button);
    }

    /**
     * Whether {@code commands} are the press actions of {@code button} in any of its banks: a press that switched the
     * control's bank ran the actions of the bank it left.
     */
    public boolean isPress(String serial, Profile active, int button, @Nullable Commands commands) {
        if (commands == null) {
            return false;
        }
        if (commands == effectiveButton(active, fallbackFor(serial, active), button)) {
            return true;
        }
        var banks = controlBanks(serial, active, button);
        return banks != null && banks.getBanks() != null && banks.getBanks().stream().anyMatch(b -> b != null && b.getButtonData() == commands);
    }

    /** The banks the control runs: the active profile's, else the base layer's; null when it has none. */
    @Nullable
    public ControlBanks controlBanks(String serial, Profile active, int control) {
        var own = active.getBanks().get(control);
        if (own != null && !own.getBanks().isEmpty()) {
            return own;
        }
        var base = fallbackFor(serial, active);
        var inherited = base == null ? null : base.getBanks().get(control);
        return inherited != null && !inherited.getBanks().isEmpty() ? inherited : null;
    }

    /** The index of the bank the control runs, 0 for its own actions; an index past its banks is the first bank. */
    public int activeBank(String serial, Profile active, int control) {
        var cb = controlBanks(serial, active, control);
        if (cb == null || banks == null) {
            return 0;
        }
        var index = banks.activeIndex(serial, control);
        return index > 0 && index <= cb.getBanks().size() ? index : 0;
    }

    /** The name of the bank the control runs, or null when the control has no banks. */
    @Nullable
    public String activeBankName(String serial, Profile active, int control) {
        var cb = controlBanks(serial, active, control);
        if (cb == null) {
            return null;
        }
        var index = activeBank(serial, active, control);
        var name = index == 0 ? cb.getFirstName() : cb.getBanks().get(index - 1).getName();
        return StringUtils.defaultIfBlank(name, "Bank " + (index + 1));
    }

    /**
     * Puts {@code commands} in place of the dial actions of the bank the control runs, when that is a further bank; false
     * when it runs its own actions, which the caller writes as usual.
     */
    public boolean setActiveBankDial(String serial, Profile active, int control, Commands commands) {
        var index = activeBank(serial, active, control);
        var banks = index == 0 ? null : controlBanks(serial, active, control);
        if (banks == null) {
            return false;
        }
        if (active.getBanks().get(control) != banks) { // the base layer's banks: the active profile takes a copy of its own
            banks = new ControlBanks(banks.getFirstName(), banks.getBanks().stream()
                                                               .map(b -> new Bank(b.getId(), b.getName(), b.getDialData(), b.getButtonData()))
                                                               .collect(Collectors.toCollection(ArrayList::new)));
            active.getBanks().put(control, banks);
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

    @Nullable
    private Bank activeBankEntry(String serial, Profile active, int control) {
        var index = activeBank(serial, active, control);
        return index == 0 ? null : controlBanks(serial, active, control).getBanks().get(index - 1);
    }

    @Nullable
    public Commands effectiveDblButton(String serial, Profile active, int button) {
        return effectiveDblButton(active, fallbackFor(serial, active), button);
    }

    @Nullable
    public Commands effectiveReleaseButton(String serial, Profile active, int button) {
        return effectiveReleaseButton(active, fallbackFor(serial, active), button);
    }

    @Nullable
    public Commands effectiveHoldButton(String serial, Profile active, int button) {
        return effectiveHoldButton(active, fallbackFor(serial, active), button);
    }

    public KnobSetting effectiveKnobSetting(String serial, Profile active, int knob) {
        return effectiveKnobSetting(active, fallbackFor(serial, active), knob);
    }

    public Map<Integer, Commands> effectiveDialData(String serial, Profile active) {
        var base = fallbackFor(serial, active);
        var data = effectiveDialData(active, base);
        for (var control : bankedControls(serial, active)) {
            if (activeBank(serial, active, control) > 0) {
                data.put(control, effectiveDial(serial, active, control));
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
