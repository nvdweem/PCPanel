package dev.niels.x11;

import java.io.IOException;

/** The X server can't be reached, refused the connection, lacks something that is needed, or went away. */
public class X11Exception extends IOException {
    public X11Exception(String message) {
        super(message);
    }

    public X11Exception(String message, Throwable cause) {
        super(message, cause);
    }
}
