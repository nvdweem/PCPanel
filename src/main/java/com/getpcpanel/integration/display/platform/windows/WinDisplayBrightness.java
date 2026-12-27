package com.getpcpanel.integration.display.platform.windows;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import com.getpcpanel.integration.display.DisplayPower.DisplayInfo;
import com.getpcpanel.integration.display.QueuedDisplayBrightness;
import com.getpcpanel.platform.WindowsBuild;
import com.sun.jna.ptr.IntByReference;

import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;

/** The monitors' brightness over DDC/CI (VCP code {@code 10}), on the monitors {@link WinDisplayPower} finds. */
@Unremovable
@WindowsBuild
@ApplicationScoped
class WinDisplayBrightness extends QueuedDisplayBrightness {
    private static final byte BRIGHTNESS = 0x10;

    /** The highest value each monitor takes, by id. */
    private volatile Map<String, Integer> highest = Map.of();

    @Override
    protected Duration refreshAfter() {
        return Duration.ofMinutes(1);
    }

    @Override
    protected Map<DisplayInfo, Float> read() {
        var max = new HashMap<String, Integer>();
        var result = WinDisplayPower.withMonitors(monitors -> {
            var levels = new LinkedHashMap<DisplayInfo, Float>();
            for (var m : monitors) {
                var current = new IntByReference();
                var maximum = new IntByReference();
                if (WinDxva2.INSTANCE.GetVCPFeatureAndVCPFeatureReply(m.handle(), BRIGHTNESS, null, current, maximum) && maximum.getValue() > 0) {
                    max.put(m.id(), maximum.getValue());
                    levels.put(new DisplayInfo(m.id(), m.name()), (float) current.getValue() / maximum.getValue());
                }
            }
            return levels;
        });
        highest = max;
        return result;
    }

    @Override
    protected boolean write(String id, float level) {
        var max = highest.get(id);
        return max != null && WinDisplayPower.withMonitors(monitors -> monitors.stream().filter(m -> m.id().equals(id)).findFirst()
                .map(m -> WinDxva2.INSTANCE.SetVCPFeature(m.handle(), BRIGHTNESS, Math.round(level * max))).orElse(false));
    }
}
