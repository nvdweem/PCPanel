package com.getpcpanel.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        active.setDialData(0, cmds("first"));
        active.setButtonData(0, cmds("first-press"));
        active.getBanks().put(0, new ControlBanks("Game", List.of(
                new Bank("b2", "Chat", cmds("second"), null),
                new Bank("b3", "Music", cmds("third"), cmds("third-press")))));
    }

    @Test
    void aPressThatSwitchedBanksIsStillThatControlsPress() {
        var ran = service.effectiveButton(SERIAL, active, 0);
        banks.setActive(SERIAL, 0, 2); // the press selected the next bank

        assertTrue(service.isPress(SERIAL, active, 0, ran));
        assertTrue(service.isPress(SERIAL, active, 0, service.effectiveButton(SERIAL, active, 0)));
        assertFalse(service.isPress(SERIAL, active, 0, cmds("elsewhere")));
    }

    @Test
    void choosingAnAppIntoABaseLayerBankChangesOnlyTheActiveProfile() {
        var base = new Profile();
        base.setName("base");
        base.setBaseLayer(true);
        var baseBank = new Bank("bb", "Base bank", cmds("base"), null);
        base.getBanks().put(5, new ControlBanks("Own", List.of(baseBank)));
        var save = new Save();
        var deviceSave = new DeviceSave(save, "pcpanel", () -> com.getpcpanel.profile.dto.LightingConfig.createAllColor("#000000"));
        deviceSave.getProfiles().add(base);
        save.getDevices().put(SERIAL, deviceSave);
        service.saveService = org.mockito.Mockito.mock(SaveService.class);
        org.mockito.Mockito.when(service.saveService.get()).thenReturn(save);
        banks.setActive(SERIAL, 5, 1);

        assertTrue(service.bankedControls(SERIAL, active).contains(5), "the base layer's banked control counts");
        assertTrue(service.setActiveBankDial(SERIAL, active, 5, cmds("chosen")));

        assertEquals("base", nameOf(baseBank.getDialData()));
        assertEquals("chosen", nameOf(active.getBanks().get(5).getBanks().getFirst().getDialData()));
        assertEquals("chosen", nameOf(service.effectiveDial(SERIAL, active, 5)));
    }

    @Test
    void firstBankIsTheControlsOwnActions() {
        assertEquals("first", nameOf(service.effectiveDial(SERIAL, active, 0)));
    }

    @Test
    void activeBankReplacesTheDialActions() {
        banks.setActive(SERIAL, 0, 2);

        assertEquals("third", nameOf(service.effectiveDial(SERIAL, active, 0)));
        assertEquals("third", nameOf(service.effectiveDialData(SERIAL, active).get(0)));
    }

    @Test
    void bankWithoutPressActionsKeepsTheControls() {
        banks.setActive(SERIAL, 0, 1);

        assertEquals("first-press", nameOf(service.effectiveButton(SERIAL, active, 0)));
        banks.setActive(SERIAL, 0, 2);
        assertEquals("third-press", nameOf(service.effectiveButton(SERIAL, active, 0)));
    }

    @Test
    void anIndexPastTheBanksIsTheFirstBank() {
        banks.setActive(SERIAL, 0, 7);

        assertEquals("first", nameOf(service.effectiveDial(SERIAL, active, 0)));
        assertEquals(0, service.activeBank(SERIAL, active, 0));
    }

    @Test
    void namesOfTheActiveBank() {
        assertEquals("Game", service.activeBankName(SERIAL, active, 0));
        banks.setActive(SERIAL, 0, 1);
        assertEquals("Chat", service.activeBankName(SERIAL, active, 0));
        assertEquals(null, service.activeBankName(SERIAL, active, 5));
    }

    @Test
    void stepWrapsAround() {
        assertEquals(1, banks.step(SERIAL, 0, 3, 1));
        assertEquals(2, banks.step(SERIAL, 0, 3, 1));
        assertEquals(0, banks.step(SERIAL, 0, 3, 1));
        assertEquals(2, banks.step(SERIAL, 0, 3, -1));
    }

    @Test
    void writingTheDialOfARunningBankChangesThatBank() {
        banks.setActive(SERIAL, 0, 1);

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

        assertTrue(names.containsAll(List.of("second", "third", "third-press")));
    }
}
