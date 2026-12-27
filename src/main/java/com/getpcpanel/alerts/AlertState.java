package com.getpcpanel.alerts;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.profile.dto.NotificationAlert;
import com.getpcpanel.profile.dto.NotificationAlert.AlertEffect;
import com.getpcpanel.profile.dto.NotificationAlert.AlertTrigger;
import com.getpcpanel.profile.dto.NotificationShow;
import com.getpcpanel.util.ExeNames;
import com.getpcpanel.util.Util;

/**
 * Which alerts are lit, free of timers and I/O so it can be tested on its own. Alerts are identified by their
 * position in the configured list, switched-off ones included; the list is in order of priority, so of the lit alerts
 * of one target the first is the top one. Each trigger keeps the positions it has lit in {@link #active}; a trigger
 * lights alerts through {@link #light} (an event) or {@link #lightExactly} (a state).
 *
 * <p>A target shows its top lit alert, or with {@link NotificationShow#allInTurn()} each lit alert in turn, top to bottom:
 * a turn lasts {@link NotificationShow#turnMs()}, made longer to finish a blink or pulse, and an effect starts at the
 * start of its turn. Unless {@link NotificationShow#atOnce()}, a turn starts by flowing from the previous alert's color
 * into its own over {@value NotificationShow#FLOW_MS} ms.
 */
final class AlertState {
    /** How often the lights are redrawn when nothing needs it sooner. */
    static final long TICK_MS = 125;
    /** How often the lights are redrawn while one pulses. */
    static final long PULSE_TICK_MS = 50;
    /** Triggers set off by an event, lit until their app gets focus or the alert's stop-after time has passed. */
    private static final Set<AlertTrigger> UNTIL_FOCUSED = EnumSet.of(AlertTrigger.TASKBAR_FLASH, AlertTrigger.NOTIFICATION);

    private List<NotificationAlert> alerts = List.of();
    /** Per trigger, the alerts it lit, with when each was first lit. */
    private final Map<AlertTrigger, Map<Integer, Long>> active = new EnumMap<>(AlertTrigger.class);
    /** Alerts shown on request, with when that ends. */
    private final Map<Integer, Long> previews = new HashMap<>();
    /** The apps with notifications at the last look, each with its newest; null before the first look. */
    @Nullable private Map<String, Long> notificationsSeen;
    /** What the last look told of each app's notifications (lower-case app). */
    private Map<String, NotificationWatch.Info> notificationInfo = Map.of();
    /** Per lit window-title alert, the title that matched and its app. */
    private final Map<Integer, String[]> matchedTitles = new HashMap<>();
    /** The apps using a microphone at the last look. */
    private Set<String> micUsers = Set.of();
    /** How each target shows more than one lit alert; absent is the top one. */
    private Map<String, NotificationShow> shows = Map.of();
    /** The lit conditions whose text gives blink rather than yes. */
    private Set<Integer> blinking = Set.of();
    /** Per target showing its alerts in turn, the turn now. */
    private final Map<String, Turn> turns = new HashMap<>();

    /**
     * The turn of alert {@code index} on a target, from {@code start} for {@code length} ms, after alert {@code previous}
     * (-1 for none) whose turn started at {@code previousStart}.
     */
    private record Turn(int index, long start, long length, int previous, long previousStart) {
    }

    /**
     * What the lights show at one moment, read in one go so a list change in between cannot mix two lists.
     * {@code targets} are the lights of the lit alerts; {@code brightness} holds, per target, the brightness of an alert
     * that sets its own.
     */
    record Frame(Set<Integer> indexes, Set<String> targets, Map<String, String> colors, Map<String, Integer> brightness, boolean pulsing, long nextTickMs,
                 Set<Integer> showing, Set<Integer> waiting) {
        Frame(Set<Integer> indexes, Set<String> targets, Map<String, String> colors, Map<String, Integer> brightness, boolean pulsing, long nextTickMs) {
            this(indexes, targets, colors, brightness, pulsing, nextTickMs, indexes, Set.of());
        }
    }

    /**
     * Takes a new list. An alert that is still the same alert (same position, trigger and app, or else the same
     * trigger, app and light elsewhere in the list) stays lit through a change of color, effect or the like;
     * switched-off and removed alerts go dark. Returns whether the list changed.
     */
    synchronized boolean configure(List<NotificationAlert> next) {
        if (next.equals(alerts)) {
            return false;
        }
        var moved = carryOver(alerts, next);
        for (var lit : active.values()) {
            var kept = remap(lit, moved, next);
            lit.clear();
            lit.putAll(kept);
        }
        var keptPreviews = remap(previews, moved, null);
        previews.clear();
        previews.putAll(keptPreviews);
        var keptTitles = new HashMap<Integer, String[]>();
        matchedTitles.forEach((i, t) -> {
            if (i < moved.length && moved[i] >= 0) {
                keptTitles.put(moved[i], t);
            }
        });
        matchedTitles.clear();
        matchedTitles.putAll(keptTitles);
        turns.replaceAll((target, t) -> {
            var index = t.index() < moved.length ? moved[t.index()] : -1;
            var previous = t.previous() >= 0 && t.previous() < moved.length ? moved[t.previous()] : -1;
            return index < 0 ? null : new Turn(index, t.start(), t.length(), previous, t.previousStart());
        });
        turns.values().removeIf(Objects::isNull);
        alerts = List.copyOf(next);
        blinking = Set.of(); // told again with the next look at the conditions
        return true;
    }

    /** How each target shows more than one lit alert; a target left out shows its top one. */
    synchronized void configureShows(Map<String, NotificationShow> next) {
        shows = Map.copyOf(next);
    }

    private NotificationShow showOf(String target) {
        return shows.getOrDefault(target, NotificationShow.DEFAULT);
    }

    /** For each old position, where that alert is in {@code next}, or -1 when it is gone. */
    private static int[] carryOver(List<NotificationAlert> old, List<NotificationAlert> next) {
        var moved = new int[old.size()];
        Arrays.fill(moved, -1);
        var taken = new boolean[next.size()];
        for (var i = 0; i < Math.min(old.size(), next.size()); i++) {
            if (sameSource(old.get(i), next.get(i))) {
                moved[i] = i;
                taken[i] = true;
            }
        }
        for (var i = 0; i < old.size(); i++) {
            for (var j = 0; moved[i] < 0 && j < next.size(); j++) {
                if (!taken[j] && sameSource(old.get(i), next.get(j)) && Objects.equals(old.get(i).target(), next.get(j).target())) {
                    moved[i] = j;
                    taken[j] = true;
                }
            }
        }
        return moved;
    }

    private static boolean sameSource(NotificationAlert a, NotificationAlert b) {
        return a.trigger() == b.trigger() && Objects.equals(a.condition(), b.condition()) && StringUtils.equalsIgnoreCase(StringUtils.strip(a.app()), StringUtils.strip(b.app()))
                && StringUtils.equalsIgnoreCase(StringUtils.stripToNull(a.source()), StringUtils.stripToNull(b.source()));
    }

    /** {@code byIndex} at the new positions; with {@code next}, alerts now switched off are left out. */
    private static Map<Integer, Long> remap(Map<Integer, Long> byIndex, int[] moved, @Nullable List<NotificationAlert> next) {
        var result = new HashMap<Integer, Long>();
        byIndex.forEach((i, v) -> {
            var j = i < moved.length ? moved[i] : -1;
            if (j >= 0 && (next == null || !next.get(j).disabled())) {
                result.put(j, v);
            }
        });
        return result;
    }

    /** Whether any alert is switched on that has to be looked after; a changed mute is told instead. */
    synchronized boolean anyEnabled() {
        return alerts.stream().anyMatch(a -> !a.disabled() && a.trigger() != AlertTrigger.MUTED);
    }

    /** Whether what shows at {@code now} stays as it is until something changes. */
    synchronized boolean still(Frame frame, long now) {
        return previews.isEmpty() && turns.isEmpty()
                && frame.showing().stream().allMatch(i -> alerts.get(i).trigger() == AlertTrigger.MUTED && effect(i) == AlertEffect.STEADY);
    }

    /** What the conditions (and muted lines) that are so show, by position, as {@code trigger}'s only lit ones. */
    synchronized void onStates(AlertTrigger trigger, Map<Integer, AlertEffect> effects, long now) {
        var lit = litBy(trigger);
        lit.keySet().retainAll(effects.keySet());
        effects.keySet().stream().filter(i -> i < alerts.size() && alerts.get(i).trigger() == trigger && !alerts.get(i).disabled())
               .forEach(i -> lit.putIfAbsent(i, now));
        if (trigger == AlertTrigger.CONDITION) {
            blinking = effects.entrySet().stream().filter(e -> e.getValue() == AlertEffect.BLINK).map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
        }
    }

    /** How alert {@code index} shows: its own effect, or a blink its condition itself asks for. */
    synchronized AlertEffect effect(int index) {
        return blinking.contains(index) ? AlertEffect.BLINK : alerts.get(index).effectOrDefault();
    }

    synchronized boolean hasTrigger(AlertTrigger trigger) {
        return alerts.stream().anyMatch(a -> !a.disabled() && a.trigger() == trigger);
    }

    synchronized void onFlash(String exe, long now) {
        light(AlertTrigger.TASKBAR_FLASH, a -> sameApp(a.app(), exe), now);
    }

    synchronized void onFlashEnded(String exe) {
        litBy(AlertTrigger.TASKBAR_FLASH).keySet().removeIf(i -> sameApp(alerts.get(i).app(), exe));
    }

    /** The user switched to {@code app}: its alerts that wait for that have done their job. */
    synchronized void onFocus(@Nullable String app) {
        if (StringUtils.isBlank(app)) {
            return;
        }
        for (var trigger : UNTIL_FOCUSED) {
            litBy(trigger).keySet().removeIf(i -> sameApp(alerts.get(i).app(), app));
        }
    }

    synchronized void onMicUsers(Set<String> users, long now) {
        micUsers = Set.copyOf(users);
        lightExactly(AlertTrigger.MIC_IN_USE, a -> micInUse(a, users), now);
    }

    /**
     * The visible top-level window titles per app (lower-case exe name without {@code .exe}): a window-title alert is
     * lit while one of its app's titles matches its pattern; one with a blank app looks at every app's titles.
     */
    synchronized void onTitles(Map<String, List<String>> titles, long now) {
        matchedTitles.clear();
        for (var i = 0; i < alerts.size(); i++) {
            var a = alerts.get(i);
            if (a.disabled() || a.trigger() != AlertTrigger.WINDOW_TITLE) {
                continue;
            }
            for (var e : titles.entrySet()) {
                if (StringUtils.isBlank(a.app()) || sameApp(a.app(), e.getKey())) {
                    var title = e.getValue().stream().filter(t -> NotificationAlert.titleMatches(a.pattern(), t)).findFirst();
                    if (title.isPresent()) {
                        matchedTitles.put(i, new String[] { title.get(), e.getKey() });
                        break;
                    }
                }
            }
        }
        lightExactly(AlertTrigger.WINDOW_TITLE, a -> titles.entrySet().stream()
                                                           .anyMatch(e -> (StringUtils.isBlank(a.app()) || sameApp(a.app(), e.getKey()))
                                                                   && e.getValue().stream().anyMatch(t -> NotificationAlert.titleMatches(a.pattern(), t))), now);
    }

    /** {@link #onNotifications(Map, long)} for apps whose notifications are told apart only by coming and going. */
    synchronized void onNotifications(Set<String> apps, long now) {
        onNotifications(apps.stream().collect(Collectors.toMap(Function.identity(), app -> 0L, Math::max)), now);
    }

    /**
     * The apps showing notifications now, each with a number that grows with every new one. An alert lights when its
     * app (or its source) appears or shows a newer notification than at the previous look; the first look only
     * records what is there. A lit alert goes dark once its app has no notifications left.
     */
    synchronized void onNotifications(Map<String, Long> newest, long now) {
        var current = newest.entrySet().stream().collect(Collectors.toMap(e -> e.getKey().toLowerCase(Locale.ROOT), Map.Entry::getValue, Math::max));
        var previous = notificationsSeen;
        notificationsSeen = current;
        litBy(AlertTrigger.NOTIFICATION).keySet().removeIf(i -> current.keySet().stream().noneMatch(app -> notifies(alerts.get(i), app)));
        if (previous == null) {
            return;
        }
        var fresh = current.entrySet().stream()
                           .filter(e -> !previous.containsKey(e.getKey()) || e.getValue() > previous.get(e.getKey()))
                           .map(Map.Entry::getKey)
                           .toList();
        if (!fresh.isEmpty()) {
            light(AlertTrigger.NOTIFICATION, a -> fresh.stream().anyMatch(app -> notifies(a, app)), now);
        }
    }

    /** {@link #onNotifications(Map, long)} with what is known of each app's notifications, kept for {@link #vars}. */
    synchronized void onNotificationInfo(Map<String, NotificationWatch.Info> info, long now) {
        notificationInfo = info.entrySet().stream().collect(Collectors.toMap(e -> e.getKey().toLowerCase(Locale.ROOT), Map.Entry::getValue, (a, b) -> a));
        onNotifications(info.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().newest(), Math::max)), now);
    }

    /** Notifications are not being looked at; the next look is a first look again. */
    synchronized void forgetNotifications() {
        notificationsSeen = null;
        notificationInfo = Map.of();
    }

    /**
     * What alert {@code index} can show in a display's text: the app it is about, and as far as its trigger tells them how
     * many notifications wait and the title and text of the newest. A notification adds up its app's notifications; a
     * window title gives the title that matched, and the number in it, such as the 3 of {@code (3)}, as the count.
     */
    synchronized NotificationVars vars(int index) {
        if (index < 0 || index >= alerts.size()) {
            return NotificationVars.NONE;
        }
        var alert = alerts.get(index);
        return switch (alert.trigger()) {
            case NOTIFICATION -> {
                var count = 0;
                NotificationWatch.Info newest = null;
                for (var e : notificationInfo.entrySet()) {
                    if (notifies(alert, e.getKey())) {
                        count += e.getValue().count();
                        if (newest == null || e.getValue().newest() > newest.newest()) {
                            newest = e.getValue();
                        }
                    }
                }
                yield new NotificationVars(trigger(alert), appName(alert.app()), count, newest == null ? null : newest.title(), newest == null ? null : newest.text());
            }
            case WINDOW_TITLE -> {
                var matched = matchedTitles.get(index);
                var title = matched == null ? null : matched[0];
                var app = StringUtils.isNotBlank(alert.app()) ? alert.app() : matched == null ? null : matched[1];
                var number = title == null ? null : TITLE_NUMBER.matcher(title);
                Integer count = number != null && number.find() ? Integer.valueOf(number.group(1)) : null;
                yield new NotificationVars(trigger(alert), appName(app), count, title, null);
            }
            case MIC_IN_USE -> {
                var app = StringUtils.isNotBlank(alert.app()) ? alert.app()
                        : micUsers.stream().filter(u -> alert.exceptAppsOrEmpty().stream().noneMatch(e -> sameMicApp(e, u))).sorted().findFirst().orElse(null);
                yield new NotificationVars(trigger(alert), appName(app), null, null, null);
            }
            case CONDITION, MUTED -> NotificationVars.NONE;
            case TASKBAR_FLASH -> new NotificationVars(trigger(alert), appName(alert.app()), null, null, null);
        };
    }

    private static String trigger(NotificationAlert alert) {
        return alert.trigger().name();
    }

    /** An unread count in a window title, such as the 3 of {@code Inbox (3)}. */
    private static final java.util.regex.Pattern TITLE_NUMBER = java.util.regex.Pattern.compile("\\((\\d+)\\)");

    /**
     * The name of an app as a person calls it: {@code WhatsApp.Root.exe} is WhatsApp, a Store app id such as
     * {@code Elgato.WaveLink_g54w8ztgkx496} WaveLink; null for none.
     */
    @Nullable
    static String appName(@Nullable String app) {
        if (StringUtils.isBlank(app)) {
            return null;
        }
        var stem = ExeNames.stem(app.strip());
        var name = stem.contains("_") ? storeAppName(stem) : StringUtils.substringBefore(stem, ".");
        return StringUtils.defaultIfBlank(name, stem);
    }

    /**
     * Whether notifications from {@code app} (lower-case) are for {@code alert}: its source when set, ignoring case,
     * else when {@code app} contains the alert app's exe name ({@code Discord.exe} matches
     * {@code com.squirrel.discord.discord}), a program's {@code -} also standing for a space ({@code intellij-idea}
     * matches {@code intellij idea}).
     */
    private static boolean notifies(NotificationAlert alert, String app) {
        if (StringUtils.isNotBlank(alert.source())) {
            return StringUtils.equalsIgnoreCase(alert.source().strip(), app);
        }
        if (StringUtils.isBlank(alert.app())) {
            return false;
        }
        var name = ExeNames.stem(alert.app()).toLowerCase(Locale.ROOT);
        return !name.isEmpty() && (app.contains(name) || app.contains(name.replace('-', ' ')));
    }

    /** Lights the switched-on alerts of {@code trigger} that {@code matches}, on top of those already lit. */
    private void light(AlertTrigger trigger, Predicate<NotificationAlert> matches, long now) {
        var lit = litBy(trigger);
        for (var i = 0; i < alerts.size(); i++) {
            var a = alerts.get(i);
            if (!a.disabled() && a.trigger() == trigger && matches.test(a)) {
                lit.putIfAbsent(i, now);
            }
        }
    }

    /** Lights exactly the switched-on alerts of {@code trigger} that {@code matches}; its others go dark. */
    private void lightExactly(AlertTrigger trigger, Predicate<NotificationAlert> matches, long now) {
        var lit = litBy(trigger);
        var keep = new HashSet<Integer>();
        for (var i = 0; i < alerts.size(); i++) {
            var a = alerts.get(i);
            if (!a.disabled() && a.trigger() == trigger && matches.test(a)) {
                keep.add(i);
            }
        }
        lit.keySet().retainAll(keep);
        keep.forEach(i -> lit.putIfAbsent(i, now));
    }

    private Map<Integer, Long> litBy(AlertTrigger trigger) {
        return active.computeIfAbsent(trigger, t -> new HashMap<>());
    }

    /** Shows alert {@code index} until {@code until}, whether or not its trigger fired and even when switched off. */
    synchronized void preview(int index, long until) {
        if (index >= 0 && index < alerts.size()) {
            previews.put(index, until);
        }
    }

    /**
     * The alerts showing at {@code now}, by position in the configured list, after dropping those whose time is
     * up: per target its top lit alert, or the one whose turn it is; a previewed one goes ahead of the rest.
     */
    synchronized Set<Integer> litIndexes(long now) {
        var result = new LinkedHashSet<Integer>();
        candidates(now).forEach((target, lit) -> result.add(current(target, lit, now)));
        return result;
    }

    /** Per target with lit alerts, those alerts in order: previewed ones first, then by position. */
    private Map<String, List<Integer>> candidates(long now) {
        for (var trigger : UNTIL_FOCUSED) {
            litBy(trigger).entrySet().removeIf(e -> expired(alerts.get(e.getKey()), e.getValue(), now));
        }
        previews.values().removeIf(until -> now >= until);
        var ordered = new ArrayList<Integer>(previews.keySet().stream().sorted().toList());
        for (var i = 0; i < alerts.size(); i++) {
            var index = i;
            if (!previews.containsKey(i) && active.values().stream().anyMatch(lit -> lit.containsKey(index))) {
                ordered.add(i);
            }
        }
        var result = new LinkedHashMap<String, List<Integer>>();
        for (var i : ordered) {
            var target = alerts.get(i).target();
            if (StringUtils.isNotBlank(target)) {
                result.computeIfAbsent(target, t -> new ArrayList<>()).add(i);
            }
        }
        turns.keySet().retainAll(result.keySet());
        return result;
    }

    /** Whether {@code target} shows its lit alerts in turn now: it does so, and none of them is previewed. */
    private boolean inTurn(String target, List<Integer> lit) {
        return showOf(target).allInTurn() && !previews.containsKey(lit.getFirst());
    }

    /** The alert {@code target} shows at {@code now} of its {@code lit} ones, moving its turn on when that is over. */
    private int current(String target, List<Integer> lit, long now) {
        if (!inTurn(target, lit)) {
            turns.remove(target);
            return lit.getFirst();
        }
        var turn = turns.get(target);
        if (turn == null || !lit.contains(turn.index())) {
            turn = new Turn(lit.getFirst(), now, turnLength(lit.getFirst(), target), -1, 0);
        } else if (now >= turn.start() + turn.length()) {
            var next = lit.get((lit.indexOf(turn.index()) + 1) % lit.size());
            var end = turn.start() + turn.length();
            var start = now - end < turnLength(next, target) ? end : now; // on the beat, unless the lights were not looked at for a turn
            turn = next == turn.index() ? new Turn(next, start, turnLength(next, target), -1, 0) : new Turn(next, start, turnLength(next, target), turn.index(), turn.start());
        }
        turns.put(target, turn);
        return turn.index();
    }

    /** How long alert {@code index}'s turn on {@code target} lasts: the turn time, made longer to end a blink or pulse. */
    private long turnLength(int index, String target) {
        var length = showOf(target).turnMs();
        var alert = alerts.get(index);
        if (alert.effectOrDefault() == AlertEffect.STEADY || alert.effectOrDefault() == AlertEffect.OFF) {
            return length;
        }
        var period = alert.periodOrDefault();
        return (length + period - 1) / period * period;
    }

    /** {@link #lit(Set, long)} for what is showing at {@code now}. */
    synchronized Map<String, String> lit(long now) {
        return lit(litIndexes(now), now);
    }

    /**
     * What is showing at {@code now}: which alerts, their colors, and when to redraw. {@code showing} are the alerts that
     * show or have a turn, {@code waiting} the lit ones under a top one.
     */
    synchronized Frame frame(long now) {
        var candidates = candidates(now);
        var indexes = new LinkedHashSet<Integer>();
        var showing = new LinkedHashSet<Integer>();
        var waiting = new LinkedHashSet<Integer>();
        candidates.forEach((target, lit) -> {
            indexes.add(current(target, lit, now));
            if (inTurn(target, lit)) {
                showing.addAll(lit);
            } else {
                showing.add(lit.getFirst());
                waiting.addAll(lit.subList(1, lit.size()));
            }
        });
        var targets = indexes.stream().map(i -> alerts.get(i).target()).collect(Collectors.toUnmodifiableSet());
        var brightness = new LinkedHashMap<String, Integer>();
        for (var i : indexes) {
            var a = alerts.get(i);
            if (a.brightnessOrNull() != null) {
                brightness.put(a.target(), a.brightnessOrNull());
            }
        }
        return new Frame(Set.copyOf(indexes), targets, lit(indexes, now), Map.copyOf(brightness), pulsing(indexes) || flowing(now), nextTickMs(indexes, now),
                Set.copyOf(showing), Set.copyOf(waiting));
    }

    /**
     * The color each target of {@code indexes} shows at {@code now}: a blink shows its color for the first half of
     * the period and its second color (black when it has none) for the other, a pulse its color scaled. An alert taking
     * turns starts its effect with its turn, and flows in from the one before.
     */
    private Map<String, String> lit(Set<Integer> indexes, long now) {
        var result = new LinkedHashMap<String, String>();
        for (var i : indexes) {
            var a = alerts.get(i);
            var turn = turns.get(a.target());
            if (turn == null || turn.index() != i) {
                result.put(a.target(), color(a, now));
                continue;
            }
            var own = color(a, now - turn.start());
            var into = now - turn.start();
            if (turn.previous() >= 0 && !showOf(a.target()).atOnce() && into < NotificationShow.FLOW_MS) {
                var from = color(alerts.get(turn.previous()), now - turn.previousStart());
                own = mix(from, own, (double) into / NotificationShow.FLOW_MS);
            }
            result.put(a.target(), own);
        }
        return result;
    }

    /** Whether a target is flowing from one alert into the next at {@code now}. */
    private boolean flowing(long now) {
        return turns.entrySet().stream().anyMatch(e -> e.getValue().previous() >= 0 && !showOf(e.getKey()).atOnce() && now - e.getValue().start() < NotificationShow.FLOW_MS);
    }

    /** {@code from} turned {@code part} (0–1) of the way into {@code to}. */
    static String mix(String from, String to, double part) {
        var a = Util.parseColorComponents(from);
        var b = Util.parseColorComponents(to);
        if (a == null || b == null) {
            return to;
        }
        var t = Math.clamp(part, 0, 1);
        return Util.formatHexString((int) Math.round(a[0] + (b[0] - a[0]) * t), (int) Math.round(a[1] + (b[1] - a[1]) * t), (int) Math.round(a[2] + (b[2] - a[2]) * t));
    }

    /** The color {@code alert} shows at {@code now}. */
    static String color(NotificationAlert alert, long now) {
        var effect = alert.effectOrDefault();
        if (effect == AlertEffect.BLINK) {
            return firstHalf(now, alert.periodOrDefault()) ? colorOf(alert) : alert.blinkColorOrOff();
        }
        return scale(colorOf(alert), intensity(effect, now, alert.periodOrDefault()));
    }

    /** A line for a light that is only on or off has no color. */
    private static String colorOf(NotificationAlert alert) {
        return StringUtils.defaultIfBlank(alert.color(), "#FFFFFF");
    }

    private static boolean firstHalf(long now, int periodMs) {
        return Math.floorMod(now, periodMs) < periodMs / 2.0;
    }

    /** Whether one of {@code indexes} pulses, so its light changes on every redraw. */
    private boolean pulsing(Set<Integer> indexes) {
        return indexes.stream().anyMatch(i -> alerts.get(i).effectOrDefault() == AlertEffect.PULSE);
    }

    /**
     * How long after {@code now} the lights of {@code indexes} need redrawing: at the next blink edge or turn, often while
     * pulsing or flowing.
     */
    private long nextTickMs(Set<Integer> indexes, long now) {
        var next = TICK_MS;
        for (var i : indexes) {
            var a = alerts.get(i);
            var turn = turns.get(a.target());
            var time = turn != null && turn.index() == i ? now - turn.start() : now;
            next = switch (a.effectOrDefault()) {
                case STEADY, OFF -> next;
                case PULSE -> Math.min(next, PULSE_TICK_MS);
                case BLINK -> Math.min(next, toNextBlinkEdge(time, a.periodOrDefault()));
            };
            if (turn != null && turn.index() == i) {
                next = Math.max(1, Math.min(next, turn.start() + turn.length() - now));
            }
        }
        return flowing(now) ? Math.min(next, PULSE_TICK_MS) : next;
    }

    private static long toNextBlinkEdge(long now, int periodMs) {
        var phase = Math.floorMod(now, periodMs);
        var half = periodMs / 2.0;
        var edge = phase < half ? half : periodMs;
        return Math.max(1, (long) Math.ceil(edge - phase));
    }

    /**
     * How bright an effect is at {@code now}, from 0 to 1 (full color). A blink is at 1 in its first half and 0 in its
     * second, which shows its second color ({@link #color}).
     */
    static double intensity(AlertEffect effect, long now, int periodMs) {
        var phase = (double) Math.floorMod(now, periodMs) / periodMs;
        return switch (effect) {
            case STEADY -> 1;
            case OFF -> 0;
            case BLINK -> phase < 0.5 ? 1 : 0;
            case PULSE -> 0.12 + 0.88 * (0.5 - 0.5 * Math.cos(2 * Math.PI * phase));
        };
    }

    /** {@code color} with each channel scaled by {@code intensity}; unchanged at full intensity. */
    private static String scale(String color, double intensity) {
        var rgb = intensity >= 1 ? null : Util.parseColorComponents(color);
        if (rgb == null) {
            return color;
        }
        return Util.formatHexString(scaleChannel(rgb[0], intensity), scaleChannel(rgb[1], intensity), scaleChannel(rgb[2], intensity));
    }

    private static int scaleChannel(int value, double intensity) {
        return (int) Math.round(value * intensity);
    }

    /** A blank app means any app not in the exceptions. Mic users can be Store app ids, so those match by name too. */
    private static boolean micInUse(NotificationAlert alert, Set<String> users) {
        if (StringUtils.isNotBlank(alert.app())) {
            return users.stream().anyMatch(u -> sameMicApp(alert.app(), u));
        }
        return users.stream().anyMatch(u -> alert.exceptAppsOrEmpty().stream().noneMatch(e -> sameMicApp(e, u)));
    }

    /**
     * {@link #sameApp}, plus a Store app id ({@code Elgato.WaveLink_g54w8ztgkx496}) matching the exe it runs
     * ({@code WaveLink.exe}) by the last part of its name.
     */
    static boolean sameMicApp(@Nullable String configured, @Nullable String user) {
        if (sameApp(configured, user)) {
            return true;
        }
        if (StringUtils.isBlank(configured) || StringUtils.isBlank(user)) {
            return false;
        }
        return StringUtils.equalsIgnoreCase(storeAppName(ExeNames.stem(configured)), storeAppName(ExeNames.stem(user)));
    }

    /** {@code Elgato.WaveLink_g54w8ztgkx496} → {@code WaveLink}; a plain name stays as it is. */
    private static String storeAppName(String name) {
        var family = name.contains("_") ? StringUtils.substringBeforeLast(name, "_") : name;
        return StringUtils.substringAfterLast("." + family, ".");
    }

    private static boolean expired(NotificationAlert alert, long since, long now) {
        var stop = alert.stopAfterSeconds();
        return stop != null && stop > 0 && now - since >= stop * 1000L;
    }

    /** Executable names compared without path, case or a trailing {@code .exe}. */
    static boolean sameApp(@Nullable String configured, @Nullable String actual) {
        return ExeNames.sameApp(configured, actual);
    }
}
