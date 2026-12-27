// Tells PCPanel which window is in front, as soon as that changes. KwinFeed loads it into KWin with PCPanel's own
// address on the session bus in place of @ADDRESS@, so no other program receives it. Works in Plasma 5 and 6.
let current = null;

function tell() {
    callDBus('@ADDRESS@', '/com/getpcpanel/Kwin/focus', 'com.getpcpanel.Kwin', 'Tell', JSON.stringify(current
        ? { pid: current.pid, windowClass: String(current.resourceClass), title: String(current.caption) } : {}));
}

function follow(window) {
    if (current) {
        try {
            current.captionChanged.disconnect(tell);
        } catch (e) {
            // the window is gone
        }
    }
    current = window || null;
    if (current) {
        current.captionChanged.connect(tell);
    }
    tell();
}

(workspace.windowActivated || workspace.clientActivated).connect(follow);
follow(workspace.activeWindow || workspace.activeClient);
