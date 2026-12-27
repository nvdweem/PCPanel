package com.getpcpanel.integration.display.platform.linux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import org.freedesktop.dbus.connections.impl.DBusConnection;
import org.freedesktop.dbus.interfaces.Properties;

import com.getpcpanel.integration.display.DisplayPower.DisplayInfo;
import com.getpcpanel.integration.display.QueuedDisplayBrightness;
import com.getpcpanel.platform.LinuxBuild;
import com.getpcpanel.util.dbus.SessionBus;
import com.getpcpanel.util.os.ProcessHelper;

import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.log4j.Log4j2;

/**
 * The monitors' brightness through KDE Plasma's own service ({@link KdeScreenBrightness}), which also has laptop
 * screens and needs no access to {@code /dev/i2c-*}; on other desktops over DDC/CI with {@code ddcutil} (VCP code
 * {@code 10}). A monitor's id is its label on Plasma, whose bus names change between logins, and its I2C bus number with
 * {@code ddcutil}.
 */
@Log4j2
@Unremovable
@LinuxBuild
@ApplicationScoped
class LinuxDisplayBrightness extends QueuedDisplayBrightness {
    static final String KDE_BUS = "org.kde.ScreenBrightness";
    private static final String KDE_PATH = "/org/kde/ScreenBrightness";
    private static final String KDE_DISPLAY = "org.kde.ScreenBrightness.Display";
    private static final Pattern VALUE = Pattern.compile("^VCP 10 C (\\d+) (\\d+)");

    @Inject ProcessHelper processes;
    @Nullable private DBusConnection connection;
    /** What a write needs to know of each monitor, by id. */
    private volatile Map<String, Target> targets = Map.of();
    private volatile boolean kde;

    /** {@code address}: Plasma's object path of the monitor, or its I2C bus. */
    private record Target(String address, int max) {
    }

    @Override
    protected Duration refreshAfter() {
        return kde ? Duration.ofSeconds(2) : Duration.ofMinutes(1);
    }

    @Override
    protected Map<DisplayInfo, Float> read() throws Exception {
        var found = new HashMap<String, Target>();
        var bus = plasma();
        kde = bus != null;
        var result = bus != null ? readPlasma(bus, found) : readDdc(found);
        targets = found;
        return result;
    }

    @Override
    protected boolean write(String id, float level) throws Exception {
        var target = targets.get(id);
        if (target == null) {
            return false;
        }
        var value = Math.round(level * target.max());
        if (!kde) {
            return new Ddcutil(processes).run(Ddcutil.TIMEOUT, "setvcp", "10", Integer.toString(value), "--bus", target.address()) != null;
        }
        var bus = plasma();
        if (bus == null) {
            return false;
        }
        bus.getRemoteObject(KDE_BUS, target.address(), KdeScreenBrightness.class).SetBrightness(value, KdeScreenBrightness.NO_INDICATOR);
        return true;
    }

    private static Map<DisplayInfo, Float> readPlasma(DBusConnection bus, Map<String, Target> found) throws Exception {
        var names = bus.getRemoteObject(KDE_BUS, KDE_PATH, Properties.class).<Object>Get(KDE_BUS, "DisplaysDBusNames");
        var paths = new ArrayList<String>();
        var labels = new ArrayList<String>();
        var values = new ArrayList<int[]>();
        for (var name : names instanceof List<?> list ? list : List.of((Object[]) names)) {
            var path = KDE_PATH + "/" + name;
            var state = bus.getRemoteObject(KDE_BUS, path, Properties.class);
            int max = state.<Integer>Get(KDE_DISPLAY, "MaxBrightness");
            if (max > 0) {
                paths.add(path);
                labels.add(state.Get(KDE_DISPLAY, "Label"));
                values.add(new int[] { state.<Integer>Get(KDE_DISPLAY, "Brightness"), max });
            }
        }
        var result = new LinkedHashMap<DisplayInfo, Float>();
        var ids = unique(labels);
        for (var i = 0; i < ids.size(); i++) {
            found.put(ids.get(i), new Target(paths.get(i), values.get(i)[1]));
            result.put(new DisplayInfo(ids.get(i), ids.get(i)), (float) values.get(i)[0] / values.get(i)[1]);
        }
        return result;
    }

    private Map<DisplayInfo, Float> readDdc(Map<String, Target> found) {
        var ddcutil = new Ddcutil(processes);
        var detected = ddcutil.run(Ddcutil.SLOW_TIMEOUT, "detect", "--brief");
        var result = new LinkedHashMap<DisplayInfo, Float>();
        for (var display : detected == null ? List.<DisplayInfo>of() : LinuxDisplayPower.parseDetect(detected.stdout())) {
            var answer = ddcutil.run(Ddcutil.TIMEOUT, "getvcp", "10", "--brief", "--bus", display.id());
            var value = answer == null ? null : parseValue(answer.stdout());
            if (value != null) {
                found.put(display.id(), new Target(display.id(), value[1]));
                result.put(display, (float) value[0] / value[1]);
            }
        }
        return result;
    }

    /** Current and highest value in {@code getvcp --brief}'s answer, such as {@code VCP 10 C 75 100}. */
    @Nullable
    static int[] parseValue(List<String> lines) {
        for (var line : lines) {
            var m = VALUE.matcher(line.strip());
            if (m.find()) {
                var max = Integer.parseInt(m.group(2));
                return max > 0 ? new int[] { Integer.parseInt(m.group(1)), max } : null;
            }
        }
        return null;
    }

    /** The session bus when Plasma's brightness service is on it, else null. */
    @Nullable
    protected synchronized DBusConnection plasma() {
        try {
            if (connection == null || !connection.isConnected()) {
                connection = SessionBus.connect();
            }
            return SessionBus.hasOwner(connection, KDE_BUS) ? connection : null;
        } catch (Exception e) {
            log.debug("No session bus for the monitors' brightness", e);
            return null;
        }
    }
}
