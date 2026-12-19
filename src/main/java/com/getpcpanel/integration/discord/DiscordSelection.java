package com.getpcpanel.integration.discord;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import dev.niels.discord.model.DiscordVoiceUser;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import one.util.streamex.StreamEx;

/**
 * Which member of your Discord voice channel each control acts on, kept in memory only. Members are ordered by display
 * name, you excluded; a control starts on the first. When the selected member leaves, the control moves to the member who
 * followed them; someone joining never moves it.
 */
@ApplicationScoped
public class DiscordSelection {
    public static final String NEXT = "next";
    public static final String PREVIOUS = "previous";
    public static final String FIRST = "first";

    private static final Comparator<DiscordVoiceUser> ORDER = Comparator.comparing((DiscordVoiceUser u) -> u.displayName(), String.CASE_INSENSITIVE_ORDER)
                                                                        .thenComparing(DiscordVoiceUser::id);

    private record Key(String serial, int control) {
    }

    @Inject DiscordService discord;
    @Inject Event<Object> eventBus;

    private Supplier<List<DiscordVoiceUser>> voiceUsers;
    private Supplier<String> selfId;
    private Consumer<Object> fire;
    private final Map<Key, DiscordVoiceUser> selected = new ConcurrentHashMap<>();

    DiscordSelection() {
    }

    DiscordSelection(Supplier<List<DiscordVoiceUser>> voiceUsers, String selfId, Consumer<Object> fire) {
        this.voiceUsers = voiceUsers;
        this.selfId = () -> selfId;
        this.fire = fire;
    }

    @PostConstruct
    void init() {
        voiceUsers = () -> discord.isAuthenticated() ? List.copyOf(discord.getVoiceUsers()) : List.of();
        selfId = () -> discord.getSelfUser() == null ? null : discord.getSelfUser().id();
        fire = eventBus::fire;
    }

    /** Your voice channel's members, you excluded, in the order a control steps through them. */
    public List<DiscordVoiceUser> members() {
        var self = selfId.get();
        return StreamEx.of(voiceUsers.get()).remove(u -> u.id().equals(self)).sorted(ORDER).toList();
    }

    /** The member the control acts on, if anyone is in the channel. */
    public Optional<DiscordVoiceUser> selected(String serial, int control) {
        var members = members();
        var index = indexOf(new Key(serial, control), members);
        return index < 0 ? Optional.empty() : Optional.of(members.get(index));
    }

    /** Selects the next, previous or first member for the control; returns who it acts on now. */
    public Optional<DiscordVoiceUser> select(String serial, int control, @Nullable String step) {
        var members = members();
        var key = new Key(serial, control);
        var current = indexOf(key, members);
        if (current < 0) {
            return Optional.empty();
        }
        var next = switch (StringUtils.defaultIfBlank(step, NEXT)) {
            case PREVIOUS -> Math.floorMod(current - 1, members.size());
            case FIRST -> 0;
            default -> Math.floorMod(current + 1, members.size());
        };
        selected.put(key, members.get(next));
        fire.accept(new DiscordSelectionChangedEvent(serial, control));
        return Optional.of(members.get(next));
    }

    /** Where the control's member is in {@code members}: the one it selected, the one after them if they left, else the first. */
    private int indexOf(Key key, List<DiscordVoiceUser> members) {
        if (members.isEmpty()) {
            return -1;
        }
        var chosen = selected.get(key);
        if (chosen == null) {
            selected.put(key, members.getFirst()); // pinned, so someone joining ahead of them by name moves nothing
            return 0;
        }
        for (var i = 0; i < members.size(); i++) {
            if (members.get(i).id().equals(chosen.id())) {
                return i;
            }
        }
        for (var i = 0; i < members.size(); i++) {
            if (ORDER.compare(members.get(i), chosen) > 0) {
                selected.put(key, members.get(i));
                return i;
            }
        }
        selected.put(key, members.getFirst());
        return 0;
    }
}
