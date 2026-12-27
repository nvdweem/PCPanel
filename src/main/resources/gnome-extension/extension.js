// Tells PCPanel which app is in front. Only the program that holds PCPanel's own bus name gets an answer, and the
// answer leaves out window titles, except of a Steam game, whose title is the only name it has. With the user's permission
// (PCPanel's setting "Titles of all windows", which puts the file TITLES next to this one) Windows gives them all.
// It keeps nothing, and GNOME switches it off while the screen is locked.
import Gio from 'gi://Gio';
import GLib from 'gi://GLib';
import {Extension} from 'resource:///org/gnome/shell/extensions/extension.js';

const NAME = 'com.getpcpanel.FocusedWindow';
const PATH = '/com/getpcpanel/FocusedWindow';
const CLIENT = 'com.getpcpanel.PCPanel.Focus';
const TITLES = 'window-titles-allowed';
const INTERFACE = `<node><interface name="${NAME}">
  <method name="Get">
    <arg type="as" direction="out" name="window"/>
  </method>
  <method name="Windows">
    <arg type="as" direction="out" name="windows"/>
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
        if (this._refuses(invocation)) {
            return;
        }
        const window = global.display.focus_window;
        const answer = [];
        if (window) {
            const windowClass = window.get_wm_class() ?? '';
            answer.push(String(window.get_pid()), windowClass, this._title(window, windowClass, false));
        }
        invocation.return_value(new GLib.Variant('(as)', [answer]));
    }

    /** Per window its process id, class, title when the user allows that, and whether it asks for attention. */
    WindowsAsync(_parameters, invocation) {
        if (this._refuses(invocation)) {
            return;
        }
        const titles = this.dir.get_child(TITLES).query_exists(null);
        const answer = [];
        for (const actor of global.get_window_actors()) {
            const window = actor.meta_window;
            if (window && !window.is_skip_taskbar()) {
                const windowClass = window.get_wm_class() ?? '';
                answer.push(String(window.get_pid()), windowClass, this._title(window, windowClass, titles),
                    window.demands_attention || window.urgent ? 'attention' : '');
            }
        }
        invocation.return_value(new GLib.Variant('(as)', [answer]));
    }

    _title(window, windowClass, allowed) {
        return allowed || windowClass.startsWith('steam_app_') ? window.get_title() ?? '' : '';
    }

    _refuses(invocation) {
        if (this._client && invocation.get_sender() === this._client) {
            return false;
        }
        invocation.return_dbus_error('org.freedesktop.DBus.Error.AccessDenied', 'Only PCPanel can ask this');
        return true;
    }
}
