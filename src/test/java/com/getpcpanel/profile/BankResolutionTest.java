package com.getpcpanel.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.CommandsType;
import com.getpcpanel.integration.profile.command.CommandProfile;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;

class BankResolutionTest {
    private static final String SERIAL = "dev";
    private BankService banks;
    private BaseLayerService service;
    private Profile active;

    private static Commands cmds(String name) {
        return new Commands(List.of(new CommandProfile(name)), CommandsType.allAtOnce);
    }

    private static String nameOf(Commands commands) {
        return ((CommandProfile) commands.getCommands().getFirst()).getProfile();
    }

    @BeforeEach
    void setUp() {
        banks = new BankService();
        service = new BaseLayerService();
        service.banks = banks;
        active = new Profile();
        active.setName("active");
        // the fader: Game (its own actions), Chat, Music
        active.setDialData(0, cmds("first"));
        active.setButtonData(0, cmds("first-press"));
        active.getBanks().put(0, new ControlBanks("Game", new ArrayList<>(List.of(
                new Bank("b2", "Chat", cmds("second"), null),
                new Bank("b3", "Music", cmds("third"), cmds("third-press"))))));
        // a button: Game and Chat, each with a press, double press, hold and release of its own
        active.setButtonData(4, cmds("mute"));
        active.setHoldButtonData(4, cmds("mute-hold"));
        var chat = new Bank("b4", "Chat", null, cmds("mute-alice"));
        chat.setDblButtonData(cmds("dbl-alice"));
        chat.setHoldButtonData(cmds("hold-alice"));
        chat.setReleaseButtonData(cmds("release-alice"));
        active.getBanks().put(4, new ControlBanks("Game", new ArrayList<>(List.of(chat))));
        active.setBankOrder(new ArrayList<>(List.of("Game", "Chat", "Music")));
    }

    private void select(String name) {
        banks.setActive(SERIAL, active.getName(), name);
    }

    @Test
    void firstBankIsTheControlsOwnActions() {
        assertEquals("first", nameOf(service.effectiveDial(SERIAL, active, 0)));
        assertEquals("Game", service.activeBankName(SERIAL, active));
    }

    @Test
    void theActiveBankSwitchesEveryControlThatHasIt() {
        select("Chat");

        assertEquals("second", nameOf(service.effectiveDial(SERIAL, active, 0)));
        assertEquals("second", nameOf(service.effectiveDialData(SERIAL, active).get(0)));
        assertEquals("mute-alice", nameOf(service.effectiveButton(SERIAL, active, 4)));
        assertEquals("dbl-alice", nameOf(service.effectiveDblButton(SERIAL, active, 4)));
        assertEquals("hold-alice", nameOf(service.effectiveHoldButton(SERIAL, active, 4)));
        assertEquals("release-alice", nameOf(service.effectiveReleaseButton(SERIAL, active, 4)));
    }

    @Test
    void aControlWithoutTheActiveBankRunsItsFirst() {
        select("Music");

        assertEquals("third", nameOf(service.effectiveDial(SERIAL, active, 0)));
        assertEquals("mute", nameOf(service.effectiveButton(SERIAL, active, 4)));
        assertEquals("mute-hold", nameOf(service.effectiveHoldButton(SERIAL, active, 4)));
        assertEquals("Game", service.activeBankName(SERIAL, active, 4));
        assertEquals("Music", service.activeBankName(SERIAL, active, 0));
    }

    @Test
    void aBankSlotWithoutActionsDoesNothing() {
        select("Chat");

        assertFalse(Commands.hasCommands(service.effectiveButton(SERIAL, active, 0)));
    }

    @Test
    void aControlWithoutBanksKeepsItsActions() {
        active.setDialData(9, cmds("plain"));
        select("Chat");

        assertEquals("plain", nameOf(service.effectiveDial(SERIAL, active, 9)));
        assertNull(service.activeBankName(SERIAL, active, 9));
    }

    @Test
    void aBankNoLongerThereIsTheFirst() {
        select("Gone");

        assertEquals("Game", service.activeBankName(SERIAL, active));
        assertEquals("first", nameOf(service.effectiveDial(SERIAL, active, 0)));
    }

    @Test
    void aPressThatSwitchedBanksIsStillThatControlsPress() {
        var ran = service.effectiveButton(SERIAL, active, 0);
        select("Music");

        assertTrue(service.isPress(SERIAL, active, 0, ran));
        assertTrue(service.isPress(SERIAL, active, 0, service.effectiveButton(SERIAL, active, 0)));
        assertFalse(service.isPress(SERIAL, active, 0, cmds("elsewhere")));
    }

    @Test
    void anEmptyControlFallsBackToTheBaseLayerInTheSameBank() {
        var base = baseLayer();
        base.setDialData(5, cmds("base-own"));
        base.getBanks().put(5, new ControlBanks("Game", new ArrayList<>(List.of(new Bank("bb", "Chat", cmds("base-chat"), null)))));

        assertEquals("base-own", nameOf(service.effectiveDial(SERIAL, active, 5)));
        select("Chat");
        assertEquals("base-chat", nameOf(service.effectiveDial(SERIAL, active, 5)));
        assertEquals("Chat", service.activeBankName(SERIAL, active, 5));
    }

    @Test
    void theBaseLayersBanksCanBeSelected() {
        var base = baseLayer();
        base.getBanks().put(5, new ControlBanks("Game", new ArrayList<>(List.of(new Bank("bb", "Base bank", cmds("base"), null)))));

        assertEquals(List.of("Game", "Chat", "Music", "Base bank"), service.bankOrder(SERIAL, active));
        select("Base bank");
        assertEquals("base", nameOf(service.effectiveDial(SERIAL, active, 5)));
        assertEquals("first", nameOf(service.effectiveDial(SERIAL, active, 0)));
    }

    @Test
    void choosingAnAppIntoABaseLayerBankChangesOnlyTheActiveProfile() {
        var base = baseLayer();
        var baseBank = new Bank("bb", "Chat", cmds("base"), null);
        base.getBanks().put(5, new ControlBanks("Game", new ArrayList<>(List.of(baseBank))));
        select("Chat");

        assertFalse(service.setActiveBankDial(SERIAL, active, 5, cmds("chosen")), "the caller writes the control's own actions");
        active.setDialData(5, cmds("chosen"));

        assertEquals("base", nameOf(baseBank.getDialData()));
        assertEquals("chosen", nameOf(service.effectiveDial(SERIAL, active, 5)));
    }

    private Profile baseLayer() {
        var base = new Profile();
        base.setName("base");
        base.setBaseLayer(true);
        var save = new Save();
        var deviceSave = new DeviceSave(save, "pcpanel", () -> com.getpcpanel.profile.dto.LightingConfig.createAllColor("#000000"));
        deviceSave.getProfiles().add(base);
        save.getDevices().put(SERIAL, deviceSave);
        service.saveService = org.mockito.Mockito.mock(SaveService.class);
        org.mockito.Mockito.when(service.saveService.get()).thenReturn(save);
        return base;
    }

    @Test
    void writingTheDialOfARunningBankChangesThatBank() {
        select("Chat");

        assertTrue(service.setActiveBankDial(SERIAL, active, 0, cmds("chosen")));

        assertEquals("chosen", nameOf(active.getBanks().get(0).getBanks().getFirst().getDialData()));
        assertEquals("first", nameOf(active.getDialData().get(0)), "the control's own actions stay");
    }

    @Test
    void writingTheDialOfTheFirstBankIsLeftToTheCaller() {
        assertEquals(false, service.setActiveBankDial(SERIAL, active, 0, cmds("chosen")));
    }

    @Test
    void bankCommandsCoverEveryBank() {
        var names = active.bankCommands().map(BankResolutionTest::nameOf).toList();

        assertTrue(names.containsAll(List.of("second", "third", "third-press", "dbl-alice", "hold-alice", "release-alice")));
    }

    @Test
    void theBankVariableNamesTheActiveBankAndTheControls() {
        select("Music");
        var root = new BankTemplateNamespace.Root(service, SERIAL, active, 4);

        assertEquals("Music", root.getName());
        assertEquals("Game", root.getControl(), "the button lacks Music");
        assertEquals(List.of("Game", "Chat", "Music"), root.getAll());
        assertEquals("Music", root.toString());
    }
}
