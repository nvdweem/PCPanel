package com.getpcpanel.integration.display;

import java.util.List;

import javax.annotation.Nullable;

import com.getpcpanel.integration.display.DisplayPower.DisplayInfo;

import io.quarkus.arc.Unremovable;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Reserve;

/** Where the brightness can't be set (macOS): no monitors. */
@Reserve
@Priority(0)
@Unremovable
@ApplicationScoped
class NoDisplayBrightness implements DisplayBrightness {
    @Override
    public List<DisplayInfo> list() {
        return List.of();
    }

    @Override
    public void set(List<String> ids, float level) {
        // there is nothing to set
    }

    @Override
    @Nullable
    public Float level(List<String> ids) {
        return null;
    }
}
