"""Opens a window: window.py <window class> <title>."""
import sys

import gi

gi.require_version('Gtk', '4.0')
from gi.repository import GLib, Gtk

GLib.set_prgname(sys.argv[1])
app = Gtk.Application()
app.connect('activate', lambda a: Gtk.ApplicationWindow(application=a, title=sys.argv[2]).present())
app.run([])
