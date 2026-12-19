package com.getpcpanel.device.provider.midi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.provider.midi.MidiPortPairing.RawPort;

class MidiPortPairingTest {
    private static RawPort port(String name) {
        return new RawPort(name, name);
    }

    @Test
    void exactNamesPair() {
        var paired = MidiPortPairing.pair(List.of(port("X-Touch One")), List.of(port("X-Touch One")));

        assertEquals(1, paired.size());
        var p = paired.getFirst();
        assertEquals("X-Touch One", p.id());
        assertEquals("X-Touch One", p.name());
        assertNotNull(p.in());
        assertNotNull(p.out());
    }

    @Test
    void windowsMidiInOutPrefixesPair() {
        var paired = MidiPortPairing.pair(List.of(port("MIDIIN2 (nanoKONTROL2)")), List.of(port("MIDIOUT2 (nanoKONTROL2)")));

        assertEquals(1, paired.size());
        assertEquals("MIDIIN2 (nanoKONTROL2)", paired.getFirst().id());
        assertEquals("MIDIOUT2 (nanoKONTROL2)", paired.getFirst().out().name());
    }

    @Test
    void inOutSuffixesPair() {
        var paired = MidiPortPairing.pair(List.of(port("Launchpad In")), List.of(port("Launchpad Out")));

        assertEquals(1, paired.size());
        assertEquals("Launchpad In", paired.getFirst().in().name());
        assertEquals("Launchpad Out", paired.getFirst().out().name());
    }

    @Test
    void unmatchedStandAlone() {
        var paired = MidiPortPairing.pair(List.of(port("A")), List.of(port("B")));

        assertEquals(2, paired.size());
        assertEquals("A", paired.get(0).id());
        assertNull(paired.get(0).out());
        assertEquals("B", paired.get(1).id());
        assertNull(paired.get(1).in());
    }

    @Test
    void duplicateNamesGetNumberedIds() {
        var paired = MidiPortPairing.pair(
                List.of(new RawPort("X-Touch One", 0), new RawPort("X-Touch One", 1)),
                List.of(new RawPort("X-Touch One", 0), new RawPort("X-Touch One", 1)));

        assertEquals(2, paired.size());
        assertEquals("X-Touch One", paired.get(0).id());
        assertEquals("X-Touch One #2", paired.get(1).id());
        assertEquals(0, paired.get(0).in().handle());
        assertEquals(0, paired.get(0).out().handle());
        assertEquals(1, paired.get(1).in().handle());
        assertEquals(1, paired.get(1).out().handle());
    }

    @Test
    void samePhysicalDeviceWinsOverName() {
        // Two identical controllers listed in opposite order: the predicate (macOS: same entity) pairs them right.
        var paired = MidiPortPairing.pair(
                List.of(new RawPort("X-Touch One", 1), new RawPort("X-Touch One", 2)),
                List.of(new RawPort("X-Touch One", 2), new RawPort("X-Touch One", 1)),
                (in, out) -> in.handle().equals(out.handle()));

        assertEquals(2, paired.size());
        assertEquals(1, paired.get(0).out().handle());
        assertEquals(2, paired.get(1).out().handle());
        assertEquals("X-Touch One #2", paired.get(1).id());
    }

    @Test
    void namePairingStillAppliesWithoutPhysicalMatch() {
        var paired = MidiPortPairing.pair(List.of(new RawPort("A In", 1)), List.of(new RawPort("A Out", 2)), (in, out) -> false);

        assertEquals(1, paired.size());
        assertNotNull(paired.getFirst().out());
    }

    @Test
    void baseNameStripsWindowsPrefixAndDirectionSuffix() {
        assertEquals("x-touch", MidiPortPairing.baseName("MIDIIN3 (X-Touch)"));
        assertEquals("launchpad", MidiPortPairing.baseName("Launchpad Output"));
    }
}
