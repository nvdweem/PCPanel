// Tells PCPanel which app is in front. Only the program that holds PCPanel's own bus name gets an answer, and the
// answer leaves out the window title, except for a Steam game, whose title is the only name it has.
// It keeps nothing, and GNOME switches it off while the screen is locked.
import Gio from 'gi://Gio';
import GLib from 'gi://GLib';
import {Extension} from 'resource:///org/gnome/shell/extensions/extension.js';

const NAME = 'com.getpcpanel.FocusedWindow';
const PATH = '/com/getpcpanel/FocusedWindow';
const CLIENT = 'com.getpcpanel.PCPanel.Focus';
const INTERFACE = `<node><interface name="${NAME}">
  <method name="Get">
    <arg type="as" direction="out" name="window"/>
  </method>
</interface></node>`;

export default class FocusedWindowExtension extends Extension {
    enable() {
        this._client = null;
        this._watch = Gio.bus_watch_name(Gio.BusType.SESSION, CLIENT, Gio.BusNameWatcherFlags.NONE,
            (_connection, _name, owner) => { this._client = owner; },
            () => { this._client = null; });
        this._object = Gio.DBusExportedObject.wrapJSObject(INTERFACE, this);
        this._object.export(Gio.DBus.session, PATH);
        this._name = Gio.bus_own_name_on_connection(Gio.DBus.session, NAME, Gio.BusNameOwnerFlags.NONE, null, null);
    }

    disable() {
        Gio.bus_unown_name(this._name);
        this._object.unexport();
        Gio.bus_unwatch_name(this._watch);
        this._name = this._object = this._watch = this._client = null;
    }

    /** The process id, the window class and a Steam game's title of the window in front; empty while there is none. */
    GetAsync(_parameters, invocation) {
        if (!this._client || invocation.get_sender() !== this._client) {
            invocation.return_dbus_error('org.freedesktop.DBus.Error.AccessDenied', 'Only PCPanel can ask this');
            return;
        }
        const window = global.display.focus_window;
        const answer = [];
        if (window) {
            const windowClass = window.get_wm_class() ?? '';
            answer.push(String(window.get_pid()), windowClass, windowClass.startsWith('steam_app_') ? window.get_title() ?? '' : '');
        }
        invocation.return_value(new GLib.Variant('(as)', [answer]));
    }
}
