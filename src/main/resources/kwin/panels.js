// Tells PCPanel how much of each screen the panels take on every side, as a part of the screen's size: KWin measures in
// other units than X does on a scaled screen. KwinFeed loads it with PCPanel's own address on the session bus in place of
// @ADDRESS@. Plasma 5 names no screens to scripts, so it tells none there.
const timer = new QTimer(); // several changes at once are one message
timer.singleShot = true;
timer.interval = 200;
timer.timeout.connect(tell);
let told = null;

function taken(screen) {
    const all = screen.geometry;
    const free = workspace.clientArea(KWin.MaximizeArea, screen, workspace.currentDesktop);
    const right = all.x + all.width;
    const bottom = all.y + all.height;
    const sides = { left: free.x - all.x, top: free.y - all.y, right: right - free.x - free.width, bottom: bottom - free.y - free.height };
    // A floating panel starts before the space it keeps free.
    workspace.windowList().filter(w => w.dock && w.output && w.output.name === screen.name).forEach(panel => {
        const at = panel.frameGeometry;
        const flat = at.width >= at.height;
        if (flat && sides.bottom >= 1 && at.y + at.height >= bottom - 1) {
            sides.bottom = Math.max(sides.bottom, bottom - at.y);
        } else if (flat && sides.top >= 1 && at.y <= all.y + 1) {
            sides.top = Math.max(sides.top, at.y + at.height - all.y);
        } else if (!flat && sides.right >= 1 && at.x + at.width >= right - 1) {
            sides.right = Math.max(sides.right, right - at.x);
        } else if (!flat && sides.left >= 1 && at.x <= all.x + 1) {
            sides.left = Math.max(sides.left, at.x + at.width - all.x);
        }
    });
    return {
        name: screen.name, left: sides.left / all.width, top: sides.top / all.height, right: sides.right / all.width, bottom: sides.bottom / all.height
    };
}

function tell() {
    const now = JSON.stringify((workspace.screens || []).map(taken));
    if (now !== told) {
        told = now;
        callDBus('@ADDRESS@', '/com/getpcpanel/Kwin/panels', 'com.getpcpanel.Kwin', 'Tell', now);
    }
}

function later() {
    if (!timer.active) {
        timer.start();
    }
}

function follow(window) {
    if (window.dock) {
        window.frameGeometryChanged.connect(later);
        later();
    }
}

if (workspace.screens) {
    workspace.windowAdded.connect(follow);
    workspace.windowRemoved.connect(later);
    workspace.screensChanged.connect(later);
    workspace.virtualScreenGeometryChanged.connect(later);
    workspace.windowActivated.connect(later); // no signal tells that a panel began or stopped to keep space free
    workspace.windowList().forEach(follow);
}
tell();
