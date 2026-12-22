package com.getpcpanel.integration.osc;

import javax.annotation.Nullable;

import com.getpcpanel.commands.StepReadingSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Reads OSC addresses for actions on a control that sends steps: the number last received on the address. */
@ApplicationScoped
public class OscStepReadings implements StepReadingSource {
    @Inject OSCService osc;

    @Override
    public String prefix() {
        return "osc:";
    }

    @Override
    @Nullable
    public Double latest(String what) {
        var value = osc.received(what);
        return value == null ? null : value.doubleValue();
    }
}
