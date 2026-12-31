package com.getpcpanel.util.dbus;

import java.util.List;
import java.util.Map;

import org.freedesktop.dbus.DBusPath;
import org.freedesktop.dbus.Struct;
import org.freedesktop.dbus.annotations.DBusInterfaceName;
import org.freedesktop.dbus.annotations.Position;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.interfaces.DBusInterface;
import org.freedesktop.dbus.messages.DBusSignal;
import org.freedesktop.dbus.types.UInt64;
import org.freedesktop.dbus.types.Variant;

/** The desktop portal's global shortcuts. The methods that ask something answer with a {@link PortalRequest}. */
@DBusInterfaceName("org.freedesktop.portal.GlobalShortcuts")
public interface PortalGlobalShortcuts extends DBusInterface {
    DBusPath CreateSession(Map<String, Variant<?>> options);

    /** Only once in a session. */
    DBusPath BindShortcuts(DBusPath session, List<Shortcut> shortcuts, String parentWindow, Map<String, Variant<?>> options);

    class Shortcut extends Struct {
        @Position(0)
        public final String id;
        @Position(1)
        public final Map<String, Variant<?>> values;

        public Shortcut(String id, Map<String, Variant<?>> values) {
            this.id = id;
            this.values = values;
        }
    }

    /** The keys went down; repeated while they are held. */
    class Activated extends DBusSignal {
        public final DBusPath session;
        public final String id;

        public Activated(String path, DBusPath session, String id, UInt64 timestamp, Map<String, Variant<?>> options) throws DBusException {
            super(path, session, id, timestamp, options);
            this.session = session;
            this.id = id;
        }
    }

    class Deactivated extends DBusSignal {
        public final DBusPath session;
        public final String id;

        public Deactivated(String path, DBusPath session, String id, UInt64 timestamp, Map<String, Variant<?>> options) throws DBusException {
            super(path, session, id, timestamp, options);
            this.session = session;
            this.id = id;
        }
    }

    /** The user gave shortcuts other keys in the desktop's settings. */
    class ShortcutsChanged extends DBusSignal {
        public final DBusPath session;
        public final List<Shortcut> shortcuts;

        public ShortcutsChanged(String path, DBusPath session, List<Shortcut> shortcuts) throws DBusException {
            super(path, session, shortcuts);
            this.session = session;
            this.shortcuts = shortcuts;
        }
    }
}
