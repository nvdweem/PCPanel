package com.getpcpanel.profile.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.descriptor.DeviceLayout;
import com.getpcpanel.device.provider.pcpanel.DescriptorFactory;
import com.getpcpanel.device.provider.pcpanel.DeviceType;

class ControlIdsTest {
    @Test
    void aPcPanelNamesItsDialsAndSliders() {
        var ids = ControlIds.of(DescriptorFactory.forType(DeviceType.PCPANEL_PRO));

        assertEquals("knob0", ids.idOf(0));
        assertEquals("slider0", ids.idOf(5));
        assertEquals(0, ids.indexOf("knob0"));
        assertEquals(0, ids.indexOf("button0"), "a dial's press is the same control");
        assertNull(ids.indexOf("sliderLight0"), "light outputs are numbered apart on a PCPanel");
    }

    @Test
    void aTemplateDeviceNamesEveryControlOfItsLayout() {
        var layout = new DeviceLayout(10, 10, List.of(
                new DeviceLayout.Item("fader", "fader", 4, 0, 0, 1, 1, 0d, "Fader"),
                new DeviceLayout.Item("lcd", "display", 9, 0, 0, 1, 1, 0d, "LCD")));
        var ids = ControlIds.of(new DeviceDescriptor("midi", "midi-template:x", "X", List.of(), List.of(), List.of(), List.of(), null, layout));

        assertEquals("fader", ids.idOf(4));
        assertEquals(9, ids.indexOf("lcd"));
        assertNull(ids.idOf(5));
    }
}
