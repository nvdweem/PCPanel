// Short download links: pcpanel.app/download/<target>/ starts the download of that file of the release
// channel.js picks and says what to do next. GitHub Pages is static and the asset names carry the version, so the page looks
// the file up via the GitHub API when it opens. Any failure points to the releases page.
(function () {
  var REPO = 'nvdweem/PCPanel';
  var LINUX = '/linux/#preparation';
  var MAC = '/mac/';

  function esc(t) { return String(t).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;'); }
  var copyId = 0;
  function cmd(text) {
    var id = 'cmd-' + (++copyId);
    return '<div class="cmd"><code id="' + id + '">' + esc(text) + '</code><button type="button" data-copy="' + id + '">Copy</button></div>';
  }

  // The same rule as packaging/linux/70-pcpanel.rules, on one line.
  var udev = '<b>Give yourself access to the PCPanel.</b> Linux blocks it until you do this once; it asks for your password.' + cmd(
    'echo \'KERNEL=="hidraw*", ATTRS{idVendor}=="04d8|0483", ATTRS{idProduct}=="eb52|a3c4|a3c5", TAG+="uaccess"\' | sudo tee /etc/udev/rules.d/70-pcpanel.rules' +
    ' && sudo udevadm control --reload-rules && sudo udevadm trigger') + 'Then unplug the PCPanel and plug it back in. Stuck? See the <a href="' + LINUX + '">Linux guide</a>.';
  var terminal = 'Open the app called <b>Terminal</b> (or Konsole). Paste commands there with <b>Ctrl+Shift+V</b> and press Enter.';
  var login = 'To have it start by itself, turn on <b>Start automatically</b> in the welcome screen (version 3.0 and newer), or later in Settings → General. ' +
    'PCPanel lives in the system tray, next to the clock: click its icon to open it.';
  var macSteps = function (file) {
    return [
      'Open <span class="file-name">' + esc(file) + '</span> and drag <b>PCPanel</b> to Applications.',
      'Open PCPanel. The first time, macOS stops it: in <b>System Settings → Privacy &amp; Security</b>, choose <b>Open Anyway</b>.',
      'In the same settings, turn on PCPanel under <b>Input Monitoring</b> so it can see your PCPanel, then start PCPanel again. The <a href="' + MAC + '">macOS notes</a> list the other permissions it asks for.'
    ];
  };
  // target -> platform name, asset name pattern, next steps for the downloaded file
  var TARGETS = {
    'windows': ['Windows', /setup\.exe$/i, function (file) {
      return [
        'Open <span class="file-name">' + esc(file) + '</span> from your downloads.',
        'If Windows SmartScreen warns about it, choose <b>More info → Run anyway</b>.',
        'Finish the installer and start PCPanel. It opens in your browser: plug in your PCPanel and click a knob to give it an action.'
      ];
    }],
    'mac': ['macOS (Apple Silicon)', /arm64\.dmg$/i, macSteps],
    'mac-intel': ['macOS (Intel)', /x86_64\.dmg$/i, macSteps],
    'appimage': ['Linux (AppImage)', /x86_64\.AppImage$/i, function (file) {
      return [
        terminal,
        udev,
        'Start PCPanel. The first time, it opens in your browser:' + cmd('cd "$(xdg-user-dir DOWNLOAD)" && chmod +x ' + file + ' && setsid -f ./' + file),
        login,
        'New versions install themselves from the notification in the app.'
      ];
    }],
    'deb': ['Debian / Ubuntu', /_amd64\.deb$/i, function (file) {
      return [
        'Install it, which also gives your user access to the PCPanel:' + cmd('sudo apt install ./' + file),
        'Start <b>PCPanel</b> from your applications menu. The first time, it opens in your browser.',
        login
      ];
    }],
    'flatpak': ['Linux (Flatpak bundle)', /\.flatpak$/i, function (file) {
      return [
        terminal,
        'Install it:' + cmd('cd "$(xdg-user-dir DOWNLOAD)" && flatpak install --user ./' + file),
        udev,
        'Start <b>PCPanel</b> from your applications menu, or with:' + cmd('setsid -f flatpak run com.getpcpanel.PCPanel'),
        login,
        'To get new versions through your software center, install from the PCPanel Flatpak repository instead, as the <a href="/#download">download options</a> show.'
      ];
    }]
  };

  var target = document.currentScript.getAttribute('data-target');
  if (target === 'auto') {
    // /download/ itself: the Windows installer on Windows; everyone else picks on the landing page.
    if (/Windows|Win64|Win32/i.test(navigator.userAgent + ' ' + (navigator.platform || ''))) target = 'windows';
    else { location.replace('/#download'); return; }
  }
  // The development build is a set of files, not one: its entry on the releases page lists them.
  if (target === 'snapshot') { location.replace('/releases/#latest-snapshot'); return; }

  var t = TARGETS[target];
  var page = document.getElementById('page');
  var title = document.getElementById('title');
  var lead = document.getElementById('lead');

  page.addEventListener('click', function (e) {
    var b = e.target.closest('[data-copy]');
    if (!b) return;
    navigator.clipboard.writeText(document.getElementById(b.dataset.copy).textContent).then(function () {
      b.textContent = 'Copied';
      setTimeout(function () { b.textContent = 'Copy'; }, 1200);
    });
  });

  function failed() {
    title.textContent = 'Pick your download';
    lead.innerHTML = 'The latest version could not be looked up right now. Every download is on the <a href="/releases/">releases</a> page.';
    page.insertAdjacentHTML('beforeend', '<div class="next"><a class="btn btn-primary" href="/releases/">Releases</a><a class="btn btn-ghost" href="/">Back to pcpanel.app</a></div>');
  }
  if (!t) { failed(); return; }

  window.pcpanelRelease(t[1], /[?&]stable\b/.test(location.search))
    .then(function (pick) {
      var rel = pick.rel, version = pick.version;
      var a = (rel.assets || []).filter(function (x) { return t[1].test(x.name); })[0];
      if (!a) return Promise.reject();
      title.textContent = 'Your download is starting';
      lead.innerHTML = 'PCPanel Community Edition <b>' + esc(version) + '</b> for ' + esc(t[0]) + '. ' +
        'Nothing yet? <a href="' + esc(a.browser_download_url) + '">Download it again</a>.' +
        (pick.dev ? ' This is a development build: it has the newest work, and is tested less than a release. ' +
          'Rather have the stable version? Get <a href="?stable">' + esc(pick.stable.tag_name.replace(/^v/, '')) + '</a>.' : '');
      page.insertAdjacentHTML('beforeend',
        '<ol class="steps">' + t[2](a.name).map(function (s) { return '<li>' + s + '</li>'; }).join('') + '</ol>' +
        '<div class="next"><a class="btn btn-ghost" href="/releases/#' + encodeURIComponent(rel.tag_name) + '">What\'s new in ' + esc(version) + '</a>' +
        '<a class="btn btn-ghost" href="/">Back to pcpanel.app</a></div>' +
        '<p class="help">Stuck? Ask in the <a href="https://github.com/' + REPO + '/discussions">discussions</a>.</p>');
      // The file downloads, so the page stays. ?nodownload shows the page alone, to check it.
      if (!/[?&]nodownload\b/.test(location.search)) location.href = a.browser_download_url;
    })
    .catch(failed);
})();
