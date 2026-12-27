"""Opens a window: window.py <window class> <title>. SIGUSR1 (GNOME) or SIGUSR2 (KWin) makes it ask for attention."""
import signal
import sys

import gi

gi.require_version('Gtk', '4.0')
from gi.repository import GLib, Gtk

GLib.set_prgname(sys.argv[1])
app = Gtk.Application()


def on(sign, action):
    GLib.unix_signal_add(GLib.PRIORITY_DEFAULT, sign, lambda: action(app.get_windows()[0]) or True)


on(signal.SIGUSR1, lambda window: window.present())
# KWin may give that window the focus; with a token it didn't hand out it never does. GNOME ignores such a request.
on(signal.SIGUSR2, lambda window: window.set_startup_id('refused'))
app.connect('activate', lambda a: Gtk.ApplicationWindow(application=a, title=sys.argv[2]).present())
app.run([])
