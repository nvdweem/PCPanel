package com.getpcpanel.agent;

import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.profile.DeviceSave;
import com.getpcpanel.profile.Profile;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.profile.setup.ControlIds;
import com.getpcpanel.profile.setup.SetupTarget;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import one.util.streamex.EntryStream;

/** Finds the devices, profiles and controls an agent names. */
@ApplicationScoped
public class AgentPlaces {
    @Inject SaveService saveService;
    @Inject DeviceHolder devices;

    /** A profile of a device. */
    public record Place(String serial, DeviceSave device, DeviceDescriptor descriptor, ControlIds ids, Profile profile) {
        public boolean isCurrent() {
            return profile.getName().equals(device.getCurrentProfileName());
        }

        /** The index of the control an agent names by its id. */
        public int control(@Nullable String id) {
            var index = id == null ? null : ids.indexOf(id);
            if (index == null) {
                throw new AgentException("There is no control '" + id + "'; get_overview gives the device's controls");
            }
            return index;
        }

        /** What a user calls the control: its name on the device. */
        public String label(int index) {
            if (descriptor.layout() != null) {
                return descriptor.layout().items().stream().filter(i -> i.index() == index).map(i -> StringUtils.defaultIfBlank(i.label(), i.controlId()))
                                 .findFirst().orElse(String.valueOf(index));
            }
            return descriptor.analogInputs().stream().filter(a -> a.index() == index).map(a -> a.label()).findFirst()
                             .or(() -> descriptor.digitalInputs().stream().filter(d -> d.index() == index).map(d -> d.label()).findFirst())
                             .orElse(String.valueOf(index));
        }

        public List<Slot> slots(int index) {
            var turns = descriptor.analogInputs().stream().anyMatch(a -> a.index() == index);
            var presses = descriptor.analogInputs().stream().anyMatch(a -> a.index() == index && a.hasButton())
                          || descriptor.digitalInputs().stream().anyMatch(d -> d.index() == index);
            return List.of(Slot.values()).stream().filter(s -> s == Slot.turn ? turns : presses).toList();
        }
    }

    /** {@code device} is a serial number; without one the only device there is. {@code profile} without a name is the current one. */
    public Place find(@Nullable String device, @Nullable String profile) {
        var all = saveService.get().getDevices();
        if (StringUtils.isBlank(device) && all.size() != 1) {
            throw new AgentException(all.isEmpty() ? "PCPanel has no devices yet" : "Say which device: " + String.join(", ", all.keySet()));
        }
        var serial = StringUtils.isBlank(device) ? all.keySet().iterator().next() : device;
        var save = all.get(serial);
        if (save == null) {
            throw new AgentException("There is no device '" + device + "'; get_overview gives them");
        }
        var descriptor = descriptor(serial, save);
        if (descriptor == null) {
            throw new AgentException("This device has to be connected once first");
        }
        var name = StringUtils.defaultIfBlank(profile, save.getCurrentProfileName());
        var found = save.getProfile(name).orElseThrow(() -> new AgentException("There is no profile '" + name + "'; get_overview gives them"));
        return new Place(serial, save, descriptor, ControlIds.of(descriptor), found);
    }

    /** The kinds of the user's devices, as a setup names the kind it is for. */
    Set<String> kinds() {
        return EntryStream.of(saveService.get().getDevices()).mapKeyValue(this::descriptor).nonNull().map(SetupTarget::of).toSet();
    }

    /** A device for something that doesn't depend on which: a connected one, else any. Null without devices. */
    @Nullable
    String any() {
        var all = saveService.get().getDevices().keySet();
        return all.stream().filter(this::isConnected).findFirst().or(() -> all.stream().findFirst()).orElse(null);
    }

    @Nullable
    DeviceDescriptor descriptor(String serial, DeviceSave save) {
        return devices.getDevice(serial).map(d -> d.descriptor()).orElseGet(save::getCapabilities);
    }

    boolean isConnected(String serial) {
        return devices.getDevice(serial).isPresent();
    }
}
