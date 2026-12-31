package com.getpcpanel.shortcuts;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.getpcpanel.integration.keyboard.KeystrokeTokens;
import com.getpcpanel.integration.keyboard.KeystrokeTokens.Modifier;

/**
 * The keys of a shortcut.
 *
 * @param key the key as {@link KeystrokeTokens#key} names it; empty for a combination of only modifiers
 */
public record KeyCombo(Set<Modifier> modifiers, String key) {
    private static final Pattern FUNCTION_KEY = Pattern.compile("F\\d{1,2}");

    /**
     * The combination a recorded text stands for. Empty for a single modifier, which is pressed all the time, and for a key that is
     * typed with and has no Ctrl, Alt or Win: as a shortcut it could no longer be typed anywhere.
     */
    public static Optional<KeyCombo> parse(@Nullable String text) {
        var tokens = KeystrokeTokens.split(text == null ? "" : text);
        if (tokens.isEmpty() || KeystrokeTokens.wheel(tokens.getLast()).isPresent() || KeystrokeTokens.isLock(text)) {
            return Optional.empty();
        }
        var modifiers = EnumSet.noneOf(Modifier.class);
        var onlyModifiers = KeystrokeTokens.modifier(tokens.getLast()) != null;
        for (var token : onlyModifiers ? tokens : tokens.subList(0, tokens.size() - 1)) {
            var modifier = KeystrokeTokens.modifier(token);
            if (modifier == null) {
                return Optional.empty();
            }
            modifiers.add(modifier);
        }
        if (onlyModifiers) {
            return modifiers.size() < 2 ? Optional.empty() : Optional.of(new KeyCombo(modifiers, ""));
        }
        var key = KeystrokeTokens.key(tokens.getLast());
        var typesNothing = FUNCTION_KEY.matcher(key).matches() || modifiers.stream().anyMatch(modifier -> modifier != Modifier.SHIFT);
        return typesNothing ? Optional.of(new KeyCombo(modifiers, key)) : Optional.empty();
    }

    public boolean onlyModifiers() {
        return key.isEmpty();
    }
}
