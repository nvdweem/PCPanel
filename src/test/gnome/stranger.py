"""Another program that tries to take the name PCPanel holds, and then asks for the window in front."""
from gi.repository import Gio, GLib

bus = Gio.bus_get_sync(Gio.BusType.SESSION)
REPLACE, DO_NOT_QUEUE = 2, 4
got = bus.call_sync('org.freedesktop.DBus', '/org/freedesktop/DBus', 'org.freedesktop.DBus', 'RequestName',
                    GLib.Variant('(su)', ('com.getpcpanel.PCPanel.Focus', REPLACE | DO_NOT_QUEUE)), None, 0, -1).unpack()[0]
print('name', 'taken' if got == 1 else 'refused')
try:
    bus.call_sync('com.getpcpanel.FocusedWindow', '/com/getpcpanel/FocusedWindow', 'com.getpcpanel.FocusedWindow', 'Get', None, None, 0, -1)
    print('answered')
except GLib.Error as e:
    print(e.message)
