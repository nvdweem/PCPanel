package com.getpcpanel.profile;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.device.Device;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;

import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** {@code {{ bank.… }}}: the profile's active bank, and the bank this control runs. */
@ApplicationScoped
public class BankTemplateNamespace implements TemplateNamespace {
    @Inject DeviceHolder devices;
    @Inject BaseLayerService baseLayer;

    @Override
    public String name() {
        return "bank";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Nullable
    @Override
    public Object root(TemplateScope scope) {
        var profile = scope.serial() == null ? null : devices.getDevice(scope.serial()).map(Device::currentProfile).orElse(null);
        return profile == null ? null : new Root(baseLayer, scope.serial(), profile, scope.control());
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("Banks: the profile's active bank")
    public static final class Root {
        private final BaseLayerService baseLayer;
        private final String serial;
        private final Profile profile;
        private final int control;

        Root(BaseLayerService baseLayer, String serial, Profile profile, int control) {
            this.baseLayer = baseLayer;
            this.serial = serial;
            this.profile = profile;
            this.control = control;
        }

        @TemplateDoc("The name of the profile's active bank; empty without banks")
        @Nullable
        public String getName() {
            return baseLayer.activeBankName(serial, profile);
        }

        @TemplateDoc("The bank this control runs: the active one, or its first when it lacks that one")
        @Nullable
        public String getControl() {
            return baseLayer.activeBankName(serial, profile, control);
        }

        @TemplateDoc("The profile's banks in order")
        public List<String> getAll() {
            return baseLayer.bankOrder(serial, profile);
        }

        @Override
        public String toString() {
            var name = getName();
            return name == null ? "" : name;
        }
    }
}
