// Short download links: pcpanel.app/download/<target>/ sends the visitor straight to the matching file of
// the latest release. GitHub Pages is static and the asset names carry the version, so each link is a tiny
// page that looks the file up via the GitHub API at click time. Any failure falls back to the release page.
(function () {
  var REPO = 'nvdweem/PCPanel';
  var API = 'https://api.github.com/repos/' + REPO + '/releases/';
  var RELEASES = 'https://github.com/' + REPO + '/releases/latest';
  // target -> [label, asset name pattern]; null pattern = the release page itself.
  var TARGETS = {
    'windows':    ['the Windows installer', /setup\.exe$/i],
    'mac':        ['the macOS (Apple Silicon) disk image', /arm64\.dmg$/i],
    'mac-intel':  ['the macOS (Intel) disk image', /x86_64\.dmg$/i],
    'deb':        ['the Debian/Ubuntu package', /_amd64\.deb$/i],
    'appimage':   ['the AppImage', /x86_64\.AppImage$/i],
    'flatpak':    ['the Flatpak bundle', /\.flatpak$/i],
    'snapshot':   ['the latest development build', null]
  };
  var target = document.currentScript.getAttribute('data-target');
  if (target === 'auto') {
    // /download/ itself: the Windows installer on Windows; everyone else picks on the landing page.
    if (/Windows|Win64|Win32/i.test(navigator.userAgent + ' ' + (navigator.platform || ''))) target = 'windows';
    else { location.replace('/'); return; }
  }
  var t = TARGETS[target];
  var msg = document.getElementById('msg');
  var link = document.getElementById('fallback');
  function go(url, label) {
    link.href = url;
    if (label) msg.textContent = 'Your download of ' + label + ' should start in a moment.';
    location.replace(url);
  }
  if (!t) { go(RELEASES); return; }
  // The snapshot release is deleted and re-created on every development build, so it can be briefly
  // missing: then show the full list (where it reappears) rather than the latest stable release.
  var snapshot = target === 'snapshot';
  var endpoint = snapshot ? 'tags/latest-snapshot' : 'latest';
  var fallback = snapshot ? 'https://github.com/' + REPO + '/releases' : RELEASES;
  fetch(API + endpoint)
    .then(function (r) { return r.ok ? r.json() : Promise.reject(); })
    .then(function (rel) {
      if (!t[1]) { go(rel.html_url); return; }
      var a = (rel.assets || []).filter(function (x) { return t[1].test(x.name); })[0];
      if (a) go(a.browser_download_url, t[0] + ' (' + (rel.tag_name || '') + ')');
      else go(rel.html_url);
    })
    .catch(function () { go(fallback); });
})();
