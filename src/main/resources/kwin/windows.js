// Tells PCPanel which windows there are and which of them ask for attention, and their titles only when the user allows
// that (@TITLES@). KwinFeed loads it while a notification light needs it, with PCPanel's own address on the session bus
// in place of @ADDRESS@, so no other program receives it. Works in Plasma 5 and 6.
const TITLES = @TITLES@;
const timer = new QTimer(); // several changes at once are one message
timer.singleShot = true;
timer.interval = 200;
timer.timeout.connect(tell);

function counts(window) {
    return window.normalWindow || window.dialog;
}

function tell() {
    const windows = workspace.windowList ? workspace.windowList() : workspace.clientList();
    callDBus('@ADDRESS@', '/com/getpcpanel/Kwin/windows', 'com.getpcpanel.Kwin', 'Tell', JSON.stringify(windows.filter(counts).map(w => ({
        pid: w.pid, windowClass: String(w.resourceClass), title: TITLES ? String(w.caption) : '', attention: w.demandsAttention
    }))));
}

function later() {
    if (!timer.active) {
        timer.start();
    }
}

function follow(window) {
    if (!counts(window)) {
        return;
    }
    window.demandsAttentionChanged.connect(later);
    if (TITLES) {
        window.captionChanged.connect(later);
    }
}

(workspace.windowAdded || workspace.clientAdded).connect(window => {
    follow(window);
    later();
});
(workspace.windowRemoved || workspace.clientRemoved).connect(later);
(workspace.windowList ? workspace.windowList() : workspace.clientList()).forEach(follow);
tell();
