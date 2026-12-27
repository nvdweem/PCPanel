#!/usr/bin/env bash
# Runs in the container (run.sh starts it): installs the extension as PCPanel does, logs in again, and checks what
# PCPanel and another program get to see.
set -u
if [ "$(id -u)" = 0 ]; then
    mkdir -p /run/dbus
    dbus-daemon --config-file=/gnome/bus.conf --fork
    chmod 666 /run/dbus/system_bus_socket
    exec setpriv --reuid=1000 --regid=1000 --clear-groups env HOME=/home/tester dbus-run-session -- bash "$0"
fi
cd ~
export XDG_RUNTIME_DIR=/tmp/run XDG_CURRENT_DESKTOP=GNOME XDG_SESSION_TYPE=wayland WAYLAND_DISPLAY=wayland-test
export GDK_BACKEND=wayland GSK_RENDERER=cairo LIBGL_ALWAYS_SOFTWARE=1 GTK_A11Y=none
mkdir -p -m 700 $XDG_RUNTIME_DIR
# GNOME Shell does not start without logind, and 45 and 47 crash without localed.
python3 -m dbusmock --system --template logind > /tmp/logind.log 2>&1 &
python3 -m dbusmock --system org.freedesktop.locale1 /org/freedesktop/locale1 org.freedesktop.locale1 > /tmp/localed.log 2>&1 &
gdbus wait --system --timeout 30 org.freedesktop.login1
gdbus wait --system --timeout 30 org.freedesktop.locale1
gdbus call --system -d org.freedesktop.locale1 -o /org/freedesktop/locale1 -m org.freedesktop.DBus.Mock.AddProperties \
    org.freedesktop.locale1 "{'Locale': <['LANG=en_US.UTF-8']>, 'X11Layout': <'us'>, 'X11Model': <''>, 'X11Variant': <''>, 'X11Options': <''>, 'VConsoleKeymap': <'us'>}" > /dev/null

failed=0
expect() { # <what> <pattern> <text>
    if grep -qE -- "$2" <<< "$3"; then echo "ok      $1"; else echo "FAILED  $1: expected /$2/, got: $3"; failed=1; fi
}
pcpanel() { /jdk/bin/java -cp "$CP" com.getpcpanel.platform.process.GnomeFocusCheck "$@" 2>&1 | grep '^> '; }
property() { gdbus call --session -d org.gnome.Shell -o /org/gnome/Shell -m org.freedesktop.DBus.Properties."$@" 2>&1; }
login() {
    gnome-shell --headless --wayland --no-x11 --virtual-monitor 1280x800 --wayland-display $WAYLAND_DISPLAY > /tmp/shell.log 2>&1 &
    shell=$!
    for _ in $(seq 60); do
        kill -0 $shell 2> /dev/null || { echo "GNOME Shell stopped:"; tail -20 /tmp/shell.log; exit 1; }
        property Get org.gnome.Shell ShellVersion > /dev/null && break
        sleep 0.5
    done
    sleep 3
    property Set org.gnome.Shell OverviewActive "<false>" > /dev/null # a window gets no focus while it is open
    sleep 1
}
logout() { kill $shell; wait $shell 2> /dev/null; }

gsettings set org.gnome.shell enabled-extensions "['other@example.org']"
login
gnome-shell --version
expect "not installed at first" "installed=false, running=false, unavailable=null" "$(pcpanel state)"
expect "installing works" "installed=true, running=false" "$(pcpanel install)"
expect "the other extensions stay" "^\['other@example.org', 'focused-window@pcpanel.app'\]$" "$(gsettings get org.gnome.shell enabled-extensions)"
logout
login
expect "it runs after the next login" "installed=true, running=true" "$(pcpanel state)"
expect "without a window it says so" "^> none" "$(pcpanel watch 1)"

pcpanel watch 30 > /tmp/watch.log &
watch=$!
sleep 3
python3 /gnome/window.py first-app "Private title" 2> /dev/null & first=$!
sleep 3
python3 /gnome/window.py steam_app_1234 "Some game" 2> /dev/null & game=$!
sleep 3
stranger=$(python3 /gnome/stranger.py)
expect "another program can't take PCPanel's name" "^name refused" "$stranger"
expect "another program gets no answer" "Only PCPanel can ask this" "$stranger"
kill $game
wait $watch
seen=$(uniq /tmp/watch.log | paste -sd' ')
expect "the window in front is followed" "none.*windowClass=first-app.*windowClass=steam_app_1234.*windowClass=first-app" "$seen"
expect "a game's title is given" "steam_app_1234, windowName=Some game" "$seen"
expect "another title is not" "^0$" "$(grep -c 'Private title' /tmp/watch.log)"
windows() { /jdk/bin/java -cp "$CP" com.getpcpanel.platform.process.DesktopWindowsCheck "$@" 2>&1 | grep '^> ' | uniq | paste -sd' '; }
python3 /gnome/window.py second-app "Second title" 2> /dev/null & second=$!
sleep 3
(sleep 3; kill -USR1 $first) &
# Before GNOME 48 a Wayland window that isn't given the front is not marked as asking for attention.
asks=' > \[first-app=null!, second-app=null]'
[ "$(gnome-shell --version | grep -oE '[0-9]+' | head -1)" -ge 48 ] || asks='$'
expect "windows asking for attention are told, without titles" "^> focus true > \[first-app=null, second-app=null]$asks" "$(windows no-titles 7)"
pcpanel titles > /dev/null
expect "titles are told when allowed" "^> focus true > \[first-app=Private title!?, second-app=Second title]" "$(windows titles 2)"
pcpanel no-titles > /dev/null
expect "and not any more afterwards" "^> focus true > \[first-app=null!?, second-app=null]" "$(windows titles 2)"
kill $first $second
expect "removing works" "installed=false" "$(pcpanel remove)"
expect "and leaves the other extensions" "^\['other@example.org'\]$" "$(gsettings get org.gnome.shell enabled-extensions)"
expect "GNOME reported no error in it" "^0$" "$(grep -c 'focused-window@pcpanel.app' /tmp/shell.log)"
kill $shell
exit $failed
