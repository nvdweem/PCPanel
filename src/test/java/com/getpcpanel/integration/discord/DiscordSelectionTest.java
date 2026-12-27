package com.getpcpanel.integration.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.niels.discord.model.DiscordVoiceUser;

class DiscordSelectionTest {
    private static final String SERIAL = "dev";
    private final List<DiscordVoiceUser> members = new ArrayList<>();
    private final List<Object> fired = new ArrayList<>();
    private DiscordSelection selection;

    private static DiscordVoiceUser user(String id, String name) {
        return new DiscordVoiceUser(id, name.toLowerCase(), name, null, 100, false);
    }

    @BeforeEach
    void setUp() {
        members.clear();
        fired.clear();
        members.addAll(List.of(user("3", "Carol"), user("1", "Alice"), user("2", "Bob")));
        selection = new DiscordSelection(() -> List.copyOf(members), "self", fired::add);
    }

    private String selectedName(int control) {
        return selection.selected(SERIAL, control).map(DiscordVoiceUser::displayName).orElse(null);
    }

    @Test
    void aMemberIsNamedAsDiscordShowsThem() {
        var view = DiscordTemplateNamespace.UserView.of(new DiscordVoiceUser("1", "alice", "Alice", null, 100, false), true);

        assertEquals("Alice", view.name());
        assertTrue(view.speaking());
    }

    @Test
    void startsOnTheFirstByName() {
        assertEquals("Alice", selectedName(0));
    }

    @Test
    void stepsAndWraps() {
        assertEquals("Bob", selection.select(SERIAL, 0, DiscordSelection.NEXT).orElseThrow().displayName());
        assertEquals("Carol", selection.select(SERIAL, 0, DiscordSelection.NEXT).orElseThrow().displayName());
        assertEquals("Alice", selection.select(SERIAL, 0, DiscordSelection.NEXT).orElseThrow().displayName());
        assertEquals("Carol", selection.select(SERIAL, 0, DiscordSelection.PREVIOUS).orElseThrow().displayName());
        assertEquals("Alice", selection.select(SERIAL, 0, DiscordSelection.FIRST).orElseThrow().displayName());
        assertEquals(new DiscordSelectionChangedEvent(SERIAL, 0), fired.getLast());
    }

    @Test
    void controlsSelectApart() {
        selection.select(SERIAL, 0, DiscordSelection.NEXT);

        assertEquals("Bob", selectedName(0));
        assertEquals("Alice", selectedName(1));
    }

    @Test
    void someoneLeavingMovesToTheNext() {
        selection.select(SERIAL, 0, DiscordSelection.NEXT); // Bob
        members.removeIf(u -> u.id().equals("2"));

        assertEquals("Carol", selectedName(0));
    }

    @Test
    void theLastLeavingMovesToTheFirst() {
        selection.select(SERIAL, 0, DiscordSelection.PREVIOUS); // Carol
        members.removeIf(u -> u.id().equals("3"));

        assertEquals("Alice", selectedName(0));
    }

    @Test
    void someoneJoiningKeepsTheSelection() {
        selection.select(SERIAL, 0, DiscordSelection.NEXT); // Bob
        members.add(user("0", "Aaron"));

        assertEquals("Bob", selectedName(0));
    }

    @Test
    void someoneJoiningKeepsAControlThatNeverStepped() {
        assertEquals("Alice", selectedName(0));
        members.add(user("0", "Aaron"));

        assertEquals("Alice", selectedName(0));
    }

    @Test
    void yourselfIsNotAMember() {
        members.add(user("self", "Me"));

        assertTrue(selection.members().stream().noneMatch(u -> u.id().equals("self")));
    }

    @Test
    void nobodyInTheChannelSelectsNobody() {
        members.clear();

        assertEquals(Optional.empty(), selection.selected(SERIAL, 0));
        assertEquals(Optional.empty(), selection.select(SERIAL, 0, DiscordSelection.NEXT));
    }
}
