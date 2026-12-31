package com.getpcpanel.device.feedback;

import javax.annotation.Nullable;

/** The virtual device that shows above the other windows now, by its serial; null when none does any more. */
public record DeviceOnScreenEvent(@Nullable String serial) {
}
