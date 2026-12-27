#!/usr/bin/env bash
# Runs in the container (run.sh starts it): checks that PCPanel follows the window in front through its script in KWin.
set -u
if [ "$(id -u)" = 0 ]; then
    exec setpriv --reuid=1000 --regid=1000 --clear-groups env HOME=/home/tester dbus-run-session -- bash "$0"
fi
cd ~
export XDG_RUNTIME_DIR=/tmp/run XDG_CURRENT_DESKTOP=KDE XDG_SESSION_TYPE=wayland WAYLAND_DISPLAY=wayland-test
export GDK_BACKEND=wayland GSK_RENDERER=cairo LIBGL_ALWAYS_SOFTWARE=1 GTK_A11Y=none QT_LOGGING_RULES='kwin_scripting.debug=true'
mkdir -p -m 700 $XDG_RUNTIME_DIR

failed=0
expect() { # <what> <pattern> <text>
    if grep -qE -- "$2" <<< "$3"; then echo "ok      $1"; else echo "FAILED  $1: expected /$2/, got: $3"; failed=1; fi
}
kwin() {
    env -u WAYLAND_DISPLAY kwin_wayland --virtual --no-lockscreen --socket $WAYLAND_DISPLAY >> /tmp/kwin.log 2>&1 &
    kwin=$!
    for _ in $(seq 60); do
        gdbus call --session -d org.kde.KWin -o /Scripting -m org.kde.kwin.Scripting.isScriptLoaded x > /dev/null 2>&1 && return
        sleep 0.5
    done
    echo "KWin did not start:"; tail -20 /tmp/kwin.log; exit 1
}
window() { python3 /gnome/window.py "$@" 2> /dev/null & }
seen() { uniq /tmp/watch.log | paste -sd' '; }

kwin
kwin_wayland --version 2> /dev/null
/jdk/bin/java -Dpcpanel.root=/tmp/pcpanel -cp "$CP" com.getpcpanel.platform.process.KwinFocusCheck 54 2>&1 | grep --line-buffered '^> ' > /tmp/watch.log &
watch=$!
sleep 4
expect "without a window it says so" "^> first none \(no window is focused\)" "$(cat /tmp/watch.log)"
window first-app "One"; first=$!
sleep 3
window second-app "Two two"; second=$!
sleep 3
expect "another program finds the address" "told 1" "$(python3 /kde/liar.py)"
sleep 1
kill $second
sleep 3
expect "windows are followed" "none.*first-app, title of 3.*second-app, title of 7.*first-app, title of 3" "$(seen)"
expect "and pushed" "pushed first-app.*pushed second-app.*pushed first-app" "$(seen)"
expect "another program isn't believed" "^0$" "$(grep -c liar /tmp/watch.log)"
gdbus call --session -d org.kde.KWin -o /KWin -m org.kde.KWin.reconfigure > /dev/null
window third-app "Three"; third=$!
sleep 2
windows() { /jdk/bin/java -Dpcpanel.root=/tmp/windows -cp "$CP" com.getpcpanel.platform.process.DesktopWindowsCheck "$@" 2>&1 | grep '^> ' | uniq | paste -sd' '; }
(sleep 3; kill -USR2 $first) &
expect "windows asking for attention are told, without titles" "^> focus true > \[first-app=null, third-app=null] > \[first-app=null!, third-app=null]" "$(windows no-titles 7)"
expect "titles are told when allowed" "^> focus true > \[first-app=One!?, third-app=Three]" "$(windows titles 2)"
titles='\[first-app=One!?, third-app=Three]'; none='\[first-app=null!?, third-app=null]'
expect "switching titles on and off works right away" "^> focus true > $titles > $none > $titles > $none\$" "$(windows switch 4)"
kill $third
kill $first $kwin
wait $kwin 2> /dev/null
kwin
sleep 11
window fourth-app "Three"
wait $watch
expect "it goes on after KWin restarted" "fourth-app, title of 5 > resolved pid [0-9]+ .*fourth-app" "$(seen)"
expect "the script is gone when PCPanel closes" "false" "$(gdbus call --session -d org.kde.KWin -o /Scripting -m org.kde.kwin.Scripting.isScriptLoaded "$(sed -n 's/^> script //p' /tmp/watch.log)")"
expect "no script file stays behind" "^0$" "$(find /tmp -maxdepth 1 -name 'pcpanel-focus*' | wc -l)"
kill $kwin
exit $failed
