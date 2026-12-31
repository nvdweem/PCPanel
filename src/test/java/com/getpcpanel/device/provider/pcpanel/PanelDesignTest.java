package com.getpcpanel.device.provider.pcpanel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import one.util.streamex.StreamEx;

class PanelDesignTest {
    @ParameterizedTest
    @EnumSource(DeviceType.class)
    void hasEveryControlOfThePanel(DeviceType type) {
        var design = PanelDesign.of(type.name());
        assertNotNull(design);
        var controls = StreamEx.of(design.parts()).filter(p -> p.kind() != PanelDesign.Kind.litLogo);
        var inputs = DescriptorFactory.forType(type).analogInputs();
        assertEquals(StreamEx.of(inputs).map(i -> i.id() + " " + i.label()).toList(), controls.map(p -> p.id() + " " + p.label()).toList());
        for (var part : design.parts()) {
            assertTrue(part.rect().x() >= 0 && part.rect().x() + part.rect().w() <= design.width(), part.id());
            assertTrue(part.rect().y() >= 0 && part.rect().bottom() <= design.height(), part.id());
        }
    }

    @Test
    void otherDevicesHaveNone() {
        assertNull(PanelDesign.of("midi-template:x"));
        assertNull(PanelDesign.of(null));
    }
}
