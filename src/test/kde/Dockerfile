# KWin without a screen, for run.sh. Fedora 39 has Plasma 5, 40 and later have Plasma 6.
ARG FEDORA
FROM registry.fedoraproject.org/fedora:${FEDORA}
RUN dnf -y --setopt=install_weak_deps=False install kwin-wayland dbus-daemon glib2 python3-gobject gtk4 procps-ng util-linux \
        mesa-dri-drivers adwaita-icon-theme gobject-introspection \
    && dnf clean all && useradd -m -u 1000 tester && dbus-uuidgen > /etc/machine-id
# Docker refuses to start a program with a capability that the container lacks (realtime scheduling).
RUN setcap -r /usr/bin/kwin_wayland
