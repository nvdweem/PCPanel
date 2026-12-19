package com.getpcpanel.profile.setup;

import com.getpcpanel.device.descriptor.DeviceDescriptor;
import com.getpcpanel.device.provider.midi.template.TemplateDescriptorFactory;

/** The kind of device a setup is for: {@code pcpanel:PCPANEL_PRO}, {@code deej:5}, {@code midi-template:<id>}. */
public final class SetupTarget {
    private SetupTarget() {
    }

    public static String of(DeviceDescriptor descriptor) {
        if (descriptor.deviceKindId().startsWith(TemplateDescriptorFactory.KIND_PREFIX)) {
            return descriptor.deviceKindId();
        }
        if ("deej".equals(descriptor.providerId())) {
            return "deej:" + descriptor.analogInputs().size();
        }
        return descriptor.providerId() + ":" + descriptor.deviceKindId();
    }
}
