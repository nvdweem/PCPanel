package com.getpcpanel.platform.autostart;

import com.getpcpanel.rest.model.dto.AutostartStateDto;

/** The registration that starts PCPanel when the user signs in, kept where the operating system reads it. */
public interface Autostart {
    AutostartStateDto state();

    /** Registers or removes PCPanel; throws an {@link AutostartException} with a message for the user when it can't. */
    void set(boolean enabled);

    class AutostartException extends RuntimeException {
        public AutostartException(String message) {
            super(message);
        }
    }
}
