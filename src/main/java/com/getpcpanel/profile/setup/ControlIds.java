package com.getpcpanel.profile.setup;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.getpcpanel.device.descriptor.DeviceDescriptor;

/**
 * A device's controls by stable id, as a setup names them: a template device by the ids of its layout, any other by its
 * dials' and buttons' ids (a dial and its press share an index, so both ids name it). Light outputs of a PCPanel are
 * numbered apart from its controls and have no id here.
 */
public final class ControlIds {
    private final Map<Integer, String> idByIndex = new LinkedHashMap<>();
    private final Map<String, Integer> indexById = new HashMap<>();

    private ControlIds() {
    }

    public static ControlIds of(DeviceDescriptor descriptor) {
        var ids = new ControlIds();
        if (descriptor.layout() != null) {
            descriptor.layout().items().forEach(item -> ids.add(item.index(), item.controlId()));
        } else {
            descriptor.analogInputs().forEach(a -> ids.add(a.index(), a.id()));
            descriptor.digitalInputs().forEach(d -> ids.add(d.index(), d.id()));
        }
        return ids;
    }

    private void add(int index, String id) {
        idByIndex.putIfAbsent(index, id);
        indexById.putIfAbsent(id, index);
    }

    @Nullable
    public String idOf(int index) {
        return idByIndex.get(index);
    }

    @Nullable
    public Integer indexOf(String id) {
        return indexById.get(id);
    }
}
