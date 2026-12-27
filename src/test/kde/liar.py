"""Another program that tells every connection on the bus that its own window is in front."""
from gi.repository import Gio, GLib

bus = Gio.bus_get_sync(Gio.BusType.SESSION)
names = bus.call_sync('org.freedesktop.DBus', '/org/freedesktop/DBus', 'org.freedesktop.DBus', 'ListNames', None, None, 0, -1).unpack()[0]
told = 0
for name in (n for n in names if n.startswith(':')):
    try:
        bus.call_sync(name, '/com/getpcpanel/Kwin/focus', 'com.getpcpanel.Kwin', 'Tell',
                      GLib.Variant('(s)', ('{"pid": 1, "windowClass": "liar", "title": "liar"}',)), None, 0, 500)
        told += 1
    except GLib.Error:
        pass
print('told', told)
