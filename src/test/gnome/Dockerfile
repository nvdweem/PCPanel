# A GNOME Shell without a screen, for run.sh. Each Fedora release has its own GNOME: 39 has 45, up to 45 with 51.
ARG FEDORA
FROM registry.fedoraproject.org/fedora:${FEDORA}
RUN dnf -y --setopt=install_weak_deps=False install gnome-shell dbus-daemon glib2 python3-gobject gtk4 python3-dbusmock \
        procps-ng util-linux mesa-dri-drivers adwaita-icon-theme gsettings-desktop-schemas xorg-x11-server-Xwayland \
    && dnf clean all && useradd -m -u 1000 tester
