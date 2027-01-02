// Which release the site's download buttons and /download/<target>/ links give. The site already shows what
// PREVIEW brings, so until a stable release of that version is out they give the development build and offer the
// stable release next to it (?stable on a short link); from then on there is only the latest stable release again,
// without a change here.
(function () {
  var PREVIEW = '3.0';
  // On beta.pcpanel.app (packaging/build-beta-site.sh) the development build is given whenever it is newer than the release.
  var BETA = false;
  var API = 'https://api.github.com/repos/nvdweem/PCPanel/releases';

  function get(path) {
    return fetch(API + path).then(function (r) { return r.ok ? r.json() : Promise.reject(); });
  }
  function before(tag, version) {
    var a = tag.replace(/^v/, '').split('.'), b = version.split('.');
    for (var i = 0; i < b.length; i++) {
      var d = (parseInt(a[i], 10) || 0) - parseInt(b[i], 10);
      if (d) return d < 0;
    }
    return false;
  }

  // The newest build of the development line in GitHub's list of releases, or undefined. `latest-snapshot` is the one that
  // installs from before each build had a tag of its own update to; other pre-releases are test builds of a branch.
  window.pcpanelDevelopmentBuild = function (rels) {
    function newest(test) {
      return rels.filter(function (r) { return !r.draft && test.test(r.tag_name); })
        .sort(function (a, b) { return (b.published_at || '').localeCompare(a.published_at || ''); })[0];
    }
    return newest(/^snapshot-\d/) || newest(/^latest-snapshot$/);
  };

  // Resolves to { rel, dev, version, stable }: the release to download, whether it is a development build, its
  // version to show, and the latest stable release. `asset` (optional) is a file name pattern the release must
  // have: a development build can lack the macOS files, and then the stable release is given. `wantStable`
  // gives the stable release in any case.
  window.pcpanelRelease = function (asset, wantStable) {
    return get('/latest').then(function (stable) {
      var latest = { rel: stable, dev: false, version: stable.tag_name.replace(/^v/, ''), stable: stable };
      if (wantStable || !(BETA || before(stable.tag_name, PREVIEW))) return latest;
      return get('?per_page=50').then(function (rels) {
        var rel = window.pcpanelDevelopmentBuild(rels) || {};
        var m = /([\d.]+)-SNAPSHOT.*\((\d+)\)/.exec(rel.name || '');
        var usable = m && (!BETA || rel.published_at > stable.published_at) && (rel.assets || []).some(function (a) { return !asset || asset.test(a.name); });
        return usable ? { rel: rel, dev: true, version: m[1] + ' build ' + m[2], stable: stable } : latest;
      }).catch(function () { return latest; });
    });
  };
})();
