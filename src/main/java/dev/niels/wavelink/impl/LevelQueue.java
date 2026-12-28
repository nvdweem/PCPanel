package dev.niels.wavelink.impl;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.annotation.Nullable;

/**
 * Sends the level and mute of a channel or mix so that Wave Link's sound follows every step.
 *
 * <p>Wave Link reports any level it is given, but changes the sound only when that level differs by 0.001 or more from the
 * one before. Smaller steps never add up, so a fader with a logarithmic curve, whose steps are that small for the lower
 * 40% of its travel, would move without being heard. Such a step is reached through a level further away.
 *
 * <p>Wave Link doesn't always handle messages sent right after each other in order, so per target the next one waits for the
 * answer to the one before; of what is asked for meanwhile, only the newest level and mute are sent.
 */
class LevelQueue {
    /** Steps smaller than this take a detour; above the 0.001 Wave Link needs, as it rounds levels. */
    private static final double SMALL_STEP = 0.0015;
    private static final double DETOUR = 0.002;
    private static final double SAME = 1e-5;
    /** How long an unanswered message holds up the next one. */
    private static final long ANSWER_MS = 1_000;

    @FunctionalInterface
    interface Sender {
        CompletableFuture<?> send(@Nullable Double level, @Nullable Boolean mute);
    }

    private static final class Target {
        @Nullable private Double level;
        @Nullable private Boolean mute;
        @Nullable private Sender sender;
        private boolean busy;
        @Nullable private Double sent;
        @Nullable private Double detour;
    }

    private final Map<String, Target> targets = new HashMap<>();

    /** @param known the target's level as Wave Link reported it, for the first level sent to it. */
    void set(String id, @Nullable Double known, @Nullable Double level, @Nullable Boolean mute, Sender sender) {
        Target target;
        synchronized (targets) {
            target = targets.computeIfAbsent(id, k -> new Target());
            if (target.sent == null) {
                target.sent = known;
            }
            target.level = level == null ? target.level : level;
            target.mute = mute == null ? target.mute : mute;
            target.sender = sender;
            if (target.busy) {
                return;
            }
            target.busy = true;
        }
        sendNext(target);
    }

    /** What a level Wave Link reports for a target stands for: on a detour the level it leads to, so nothing shows the detour. */
    @Nullable
    Double reported(String id, @Nullable Double level) {
        synchronized (targets) {
            var target = targets.get(id);
            if (level == null || target == null || target.detour == null || target.sent == null || Math.abs(level - target.detour) > SAME) {
                return level;
            }
            return target.sent;
        }
    }

    /** Forgets everything: on a new connection nothing is on its way. */
    void clear() {
        synchronized (targets) {
            targets.clear();
        }
    }

    private void sendNext(Target target) {
        Double level;
        Boolean mute;
        Sender sender;
        Double detour;
        synchronized (targets) {
            level = target.level;
            mute = target.mute;
            sender = target.sender;
            if (sender == null || (level == null && mute == null)) {
                target.busy = false;
                return;
            }
            target.level = null;
            target.mute = null;
            detour = level == null || target.sent == null ? null : detour(target.sent, level);
            if (level != null) {
                target.sent = level;
                target.detour = detour;
            }
        }
        try {
            var done = detour == null
                    ? answered(sender.send(level, mute))
                    : answered(sender.send(detour, null)).thenCompose(x -> answered(sender.send(level, mute)));
            done.whenComplete((x, ex) -> {
                if (ex == null) {
                    sendNext(target);
                } else {
                    stop(target);
                }
            });
        } catch (RuntimeException e) {
            stop(target);
            throw e;
        }
    }

    private void stop(Target target) {
        synchronized (targets) {
            target.busy = false;
        }
    }

    /** Completes once Wave Link answered, whatever the answer, or did not in time. */
    private static CompletableFuture<Object> answered(CompletableFuture<?> answer) {
        return answer.<Object>handle((x, ex) -> null).completeOnTimeout(null, ANSWER_MS, TimeUnit.MILLISECONDS);
    }

    /** A level far enough from both {@code from} and {@code to}, or null when the step between them is large enough by itself. */
    @Nullable
    static Double detour(double from, double to) {
        if (from == to || Math.abs(to - from) >= SMALL_STEP) {
            return null;
        }
        if (to > from) {
            return to + DETOUR <= 1 ? to + DETOUR : to - 2 * DETOUR;
        }
        return to >= DETOUR ? to - DETOUR : to + 2 * DETOUR;
    }
}
