package com.getpcpanel.device.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.integration.profile.command.CommandProfile;
import com.getpcpanel.integration.profile.command.CommandSelectBank;
import com.getpcpanel.profile.dto.OutputSetting;
import com.getpcpanel.profile.BankService;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;
import com.getpcpanel.profile.dto.LightingConfig;
import com.getpcpanel.rest.EventBroadcaster;
import com.getpcpanel.rest.model.dto.ControlAssignmentsUpdateDto;

import jakarta.enterprise.event.Event;

class DeviceResourceBanksTest {
    private DeviceResource sut;
    private Profile profile;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        var save = new Save();
        var ds = new DeviceSave(save, "midi", () -> LightingConfig.createAllColor("#000000"));
        profile = ds.getProfiles().getFirst();
        save.getDevices().put("s", ds);
        sut = new DeviceResource();
        sut.saveService = mock(SaveService.class);
        when(sut.saveService.get()).thenReturn(save);
        sut.eventBus = mock(Event.class);
        sut.bankService = new BankService();
        sut.broadcaster = mock(EventBroadcaster.class);
    }

    private static Commands cmds(String name) {
        return new Commands(List.of(new CommandProfile(name)), CommandsType.allAtOnce);
    }

    private static ControlBanks controlBanks(String first, Bank... banks) {
        return new ControlBanks(first, new ArrayList<>(List.of(banks)));
    }

    private ControlAssignmentsUpdateDto banks(ControlBanks banks) {
        return new ControlAssignmentsUpdateDto(null, null, null, null, null, null, banks);
    }

    @Test
    void aTemplatedConditionBecomesTheLightsList() {
        sut.setOutput("s", profile.getName(), 4, new OutputSetting(null, "{{#if muted}}true{{#else}}off{{/if}}"));

        var lines = profile.notificationsOf("control:4");
        assertEquals("muted", lines.getFirst().condition());
        assertFalse(String.valueOf(profile.getOutputData().get(4)).contains("{{"));
        verify(sut.broadcaster).resend("s");

        sut.setOutput("s", profile.getName(), 4, new OutputSetting("text", null));
        assertEquals(lines, profile.notificationsOf("control:4"), "another field leaves the conditions alone");
    }

    @Test
    void banksAreStoredForTheControlAndJoinTheProfilesOrder() {
        sut.setControlAssignments("s", profile.getName(), 4, banks(controlBanks("Game", new Bank("chat", "Chat", Commands.EMPTY, null))));

        assertEquals("Chat", profile.getBanks().get(4).getBanks().getFirst().getName());
        assertEquals(List.of("Game", "Chat"), profile.getBankOrder());
        verify(sut.broadcaster).resend("s");
    }

    @Test
    void aControlsBanksFollowTheProfilesOrder() {
        profile.setBankOrder(new ArrayList<>(List.of("Alice", "Normal")));
        profile.getBanks().put(1, controlBanks("Alice"));
        profile.setButtonData(4, cmds("normal"));

        sut.setControlAssignments("s", profile.getName(), 4, banks(controlBanks("Normal", new Bank("a", "Alice", null, cmds("alice")))));

        assertEquals("Alice", profile.getBanks().get(4).getFirstName(), "the first bank in the order is the control's own actions");
        assertEquals("alice", ((CommandProfile) profile.getButtonData().get(4).getCommands().getFirst()).getProfile());
        assertEquals("normal", ((CommandProfile) profile.getBanks().get(4).getBanks().getFirst().getButtonData().getCommands().getFirst()).getProfile());
    }

    @Test
    void noBanksRemovesThemAndTheirName() {
        profile.getBanks().put(4, controlBanks("Game", new Bank("chat", "Chat", Commands.EMPTY, null)));
        profile.setBankOrder(new ArrayList<>(List.of("Game", "Chat")));

        sut.setControlAssignments("s", profile.getName(), 4, banks(new ControlBanks(null, new ArrayList<>())));

        assertFalse(profile.getBanks().containsKey(4));
        assertEquals(List.of(), profile.getBankOrder());
    }

    @Test
    void aNamedFirstBankIsKeptWithoutFurtherBanks() {
        sut.setControlAssignments("s", profile.getName(), 4, banks(controlBanks("Game")));

        assertEquals("Game", profile.getBanks().get(4).getFirstName());
    }

    @Test
    void otherFieldsLeaveTheBanksAlone() {
        profile.getBanks().put(4, controlBanks("Game", new Bank("chat", "Chat", Commands.EMPTY, null)));

        sut.setControlAssignments("s", profile.getName(), 4, new ControlAssignmentsUpdateDto(Commands.EMPTY, null, null, null, null, null, null));

        assertTrue(profile.getBanks().containsKey(4));
    }

    @Test
    void renamingABankRenamesItEverywhere() {
        profile.getBanks().put(1, controlBanks("Normal", new Bank("x", "Alice", null, null)));
        profile.getBanks().put(4, controlBanks("Alice"));
        profile.setButtonData(7, new Commands(List.of(new CommandSelectBank("Alice")), CommandsType.allAtOnce));
        sut.bankService.setActive("s", profile.getName(), "Alice");

        assertEquals(200, sut.renameBank("s", profile.getName(), new DeviceResource.BankRenameDto("Alice", "Carol")).getStatus());

        assertEquals("Carol", profile.getBanks().get(1).getBanks().getFirst().getName());
        assertEquals("Carol", profile.getBanks().get(4).getFirstName());
        assertEquals(List.of("Normal", "Carol"), profile.getBankOrder());
        assertEquals("Carol", ((CommandSelectBank) profile.getButtonData().get(7).getCommands().getFirst()).getBank());
        assertEquals("Carol", sut.bankService.active("s", profile.getName()));
    }

    private Profile otherProfileSelectingAlice(String name) {
        var other = new Profile(name, () -> LightingConfig.createAllColor("#000000"));
        other.setButtonData(7, new Commands(List.of(new CommandSelectBank("Alice")), CommandsType.allAtOnce));
        sut.saveService.get().getDeviceSave("s").getProfiles().add(other);
        sut.bankService.setActive("s", name, "Alice");
        return other;
    }

    private static String selectedBank(Profile profile) {
        return ((CommandSelectBank) profile.getButtonData().get(7).getCommands().getFirst()).getBank();
    }

    @Test
    void renamingABaseLayerBankRenamesItForTheProfilesThatUseIt() {
        profile.setBaseLayer(true);
        profile.getBanks().put(1, controlBanks("Normal", new Bank("x", "Alice", null, null)));
        var inherits = otherProfileSelectingAlice("Inherits");
        var ownBank = otherProfileSelectingAlice("Own bank");
        ownBank.getBanks().put(1, controlBanks("Alice"));

        sut.renameBank("s", profile.getName(), new DeviceResource.BankRenameDto("Alice", "Carol"));

        assertEquals("Carol", selectedBank(inherits));
        assertEquals("Carol", sut.bankService.active("s", "Inherits"));
        assertEquals("Alice", selectedBank(ownBank), "a profile with its own bank of that name keeps it");
        assertEquals("Alice", ownBank.getBanks().get(1).getFirstName());
        assertEquals("Alice", sut.bankService.active("s", "Own bank"));
    }

    @Test
    void renamingABankOfAnotherProfileLeavesTheRestAlone() {
        profile.getBanks().put(1, controlBanks("Normal", new Bank("x", "Alice", null, null)));
        var other = otherProfileSelectingAlice("Other");

        sut.renameBank("s", profile.getName(), new DeviceResource.BankRenameDto("Alice", "Carol"));

        assertEquals("Alice", selectedBank(other));
    }

    @Test
    void aNameInUseIsRefused() {
        profile.getBanks().put(1, controlBanks("Normal", new Bank("x", "Alice", null, null)));

        assertEquals(409, sut.renameBank("s", profile.getName(), new DeviceResource.BankRenameDto("Alice", "normal")).getStatus());
        assertEquals("Alice", profile.getBanks().get(1).getBanks().getFirst().getName());
    }

    @Test
    void orderingTheBanksMovesEveryControlsChips() {
        profile.setDialData(1, cmds("normal"));
        profile.getBanks().put(1, controlBanks("Normal", new Bank("x", "Music", cmds("music"), null)));
        profile.getBanks().put(2, controlBanks("Normal", new Bank("y", "Alice", null, null)));

        sut.orderBanks("s", profile.getName(), List.of("Music", "Alice", "Normal"));

        assertEquals(List.of("Music", "Alice", "Normal"), profile.getBankOrder());
        assertEquals("Music", profile.getBanks().get(1).getFirstName());
        assertEquals("music", ((CommandProfile) profile.getDialData().get(1).getCommands().getFirst()).getProfile());
        assertEquals("Alice", profile.getBanks().get(2).getFirstName());
    }
}
