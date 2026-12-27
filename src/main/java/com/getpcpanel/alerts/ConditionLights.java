package com.getpcpanel.alerts;

import com.getpcpanel.util.coloroverride.ColorOverrideHolder;
import com.getpcpanel.util.coloroverride.IOverrideColorProvider;
import com.getpcpanel.util.coloroverride.IOverrideColorProviderProvider;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The colors of the conditions that are so, "Is muted" among them; {@link AlertService} sets them. They come below the
 * music visualizer, which notifications come above.
 */
@Priority(0)
@ApplicationScoped
public class ConditionLights implements IOverrideColorProviderProvider {
    private final ColorOverrideHolder holder = new ColorOverrideHolder();

    ColorOverrideHolder holder() {
        return holder;
    }

    @Override
    public IOverrideColorProvider getOverrideColorProvider() {
        return holder;
    }
}
