package com.getpcpanel.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.integration.profile.command.CommandProfile;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;

class ProfileBanksTest {
    private static Commands cmds(String name) {
        return new Commands(List.of(new CommandProfile(name)), CommandsType.allAtOnce);
    }

    private static String nameOf(Commands commands) {
        return ((CommandProfile) commands.getCommands().getFirst()).getProfile();
    }

    private static ControlBanks banks(String first, Bank... banks) {
        return new ControlBanks(first, new ArrayList<>(List.of(banks)));
    }

    @Test
    void controlsThatDisagreeOnTheOrderFollowTheProfile() {
        var profile = new Profile();
        profile.setDialData(1, cmds("b-own"));
        profile.getBanks().put(0, banks("A", new Bank("x", "B", null, null)));
        profile.getBanks().put(1, banks("B", new Bank("y", "A", cmds("b-a"), null)));

        ProfileBanks.normalize(profile);

        assertEquals(List.of("A", "B"), profile.getBankOrder());
        assertEquals("A", profile.getBanks().get(1).getFirstName());
        assertEquals("b-a", nameOf(profile.getDialData().get(1)));
        assertEquals("b-own", nameOf(profile.getBanks().get(1).getBanks().getFirst().getDialData()));
    }

    @Test
    void theOrderKeepsOnlyNamesAControlHas() {
        var profile = new Profile();
        profile.setBankOrder(new ArrayList<>(List.of("Gone", "A")));
        profile.getBanks().put(0, banks("A", new Bank("x", "New", null, null)));

        ProfileBanks.normalize(profile);

        assertEquals(List.of("A", "New"), profile.getBankOrder());
    }

    @Test
    void reorderingMovesTheOwnActions() {
        var profile = new Profile();
        var press = cmds("normal");
        profile.setButtonData(2, press);
        profile.getBanks().put(2, banks("Normal", new Bank("x", "Alice", null, cmds("alice"))));
        profile.setBankOrder(new ArrayList<>(List.of("Normal", "Alice")));

        assertEquals(java.util.Set.of(2), ProfileBanks.reorder(profile, List.of("Alice")));

        assertEquals(List.of("Alice", "Normal"), profile.getBankOrder());
        assertEquals("alice", nameOf(profile.getButtonData().get(2)));
        assertSame(press, profile.getBanks().get(2).getBanks().getFirst().getButtonData());
    }

    @Test
    void renamingIsCaseBlindAndRefusesATakenName() {
        var profile = new Profile();
        profile.getBanks().put(0, banks("Normal", new Bank("x", "Alice", null, null)));

        assertFalse(ProfileBanks.rename(profile, "alice", "NORMAL"));
        assertTrue(ProfileBanks.rename(profile, "alice", "ALICE"), "a new spelling of the same name");
        assertEquals("ALICE", profile.getBanks().get(0).getBanks().getFirst().getName());
        assertFalse(ProfileBanks.rename(profile, "Bob", "Carol"));
    }
}
