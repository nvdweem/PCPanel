package com.getpcpanel.report;

import java.util.Map;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.platform.IProcessHelper;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.rest.PlatformResource;
import com.getpcpanel.util.io.FileUtil;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import one.util.streamex.StreamEx;

/**
 * The facts about a running install that a reporter can never be expected to supply accurately:
 * exact build, how it was packaged, which devices are actually connected and which integrations are
 * switched on. Rendered as plain text so it stays readable pasted into an issue.
 *
 * <p>Only the on/off state of each integration is reported, never its configuration — the
 * configuration is a separate, opt-in attachment that goes through {@link ProfileRedactor}.
 */
@ApplicationScoped
public class SystemInfoCollector {
    @Inject PlatformResource platform;
    @Inject DeviceHolder devices;
    @Inject SaveService saveService;
    @Inject FileUtil fileUtil;
    // Platform-gated bean: only the running OS's process helper is in the build, so this is Instance<>.
    @Inject Instance<IProcessHelper> processHelper;
    @Inject Instance<ISndCtrl> sndCtrl;

    public String collect() {
        var info = platform.get();
        var save = saveService.get();
        var out = new StringBuilder();

        out.append("PCPanel — system information\n\n");

        out.append("Application\n");
        append(out, "version", info.version());
        if (StringUtils.isNotBlank(info.branch()) || StringUtils.isNotBlank(info.commit())) {
            append(out, "build", StringUtils.defaultString(info.branch()) + " @ " + StringUtils.defaultString(info.commit()));
        }
        append(out, "packaging", packaging(info.flatpak()));
        append(out, "runtime", runtime());
        append(out, "auto update", String.valueOf(info.autoUpdate()));
        append(out, "data directory", String.valueOf(fileUtil.getRoot()));

        out.append("\nOperating system\n");
        append(out, "reported as", info.os());
        append(out, "name", System.getProperty("os.name"));
        append(out, "version", System.getProperty("os.version"));
        append(out, "architecture", System.getProperty("os.arch"));

        var connected = devices.all();
        out.append("\nDevices (").append(connected.size()).append(" connected)\n");
        if (connected.isEmpty()) {
            out.append("  none\n");
        }
        for (var device : connected) {
            var descriptor = device.descriptor();
            out.append("  - ").append(descriptor.displayName())
               .append(" [").append(descriptor.providerId()).append('/').append(descriptor.deviceKindId()).append(']')
               .append(" serial ").append(device.getSerialNumber()).append('\n');
        }

        appendFocusDiagnostics(out);
        appendSection(out, "Audio backend", sndCtrl.isResolvable() ? sndCtrl.get().audioDiagnostics() : Map.of());
        appendAudioDevices(out);

        out.append("\nIntegrations enabled\n");
        append(out, "obs", String.valueOf(save.isObsEnabled()));
        append(out, "voicemeeter", String.valueOf(save.isVoicemeeterEnabled()));
        append(out, "streamDeck", String.valueOf(save.isStreamDeckEnabled()));
        append(out, "osc", String.valueOf(save.isOscEnabled()));
        append(out, "wave link", String.valueOf(save.getWaveLink() != null && save.getWaveLink().enabled()));
        append(out, "mqtt", String.valueOf(save.getMqtt() != null && save.getMqtt().enabled()));
        append(out, "discord", String.valueOf(save.getDiscord() != null && save.getDiscord().enabled()));
        append(out, "home assistant servers", String.valueOf(save.getHomeAssistantServers() == null ? 0 : save.getHomeAssistantServers().size()));
        append(out, "overlay", String.valueOf(save.isOverlayEnabled()));

        return out.toString();
    }

    /**
     * Whether the focused window can be resolved here, and if not, what each helper said. On Linux this is
     * the difference between "focus volume is broken" and "this desktop has no API for it", and it is not
     * something a reporter can look up — the previous round of #151 cost a full round trip just to learn
     * which desktop session was in use. Probed live, so it is present even when the reporter never used the
     * feature. Empty (and so omitted) on the platforms that answer the question from the OS directly.
     */
    private void appendFocusDiagnostics(StringBuilder out) {
        appendSection(out, "Focused-window detection",
                processHelper.isResolvable() ? processHelper.get().focusDiagnostics() : Map.of());
    }

    /**
     * The audio devices present, with the ids actions store. An action pointing at an id missing here is aimed at a
     * device that is gone or that Windows has given a new id.
     */
    private void appendAudioDevices(StringBuilder out) {
        if (!sndCtrl.isResolvable()) {
            return;
        }
        var audioDevices = StreamEx.ofValues(sndCtrl.get().getDevicesMap())
                .sortedBy(d -> (d.dataflow() == null ? "" : d.dataflow().name()) + d.name())
                .toList();
        out.append("\nAudio devices (").append(audioDevices.size()).append(" present)\n");
        for (var device : audioDevices) {
            out.append("  - ").append(device.name())
               .append(" [").append(device.dataflow() == null ? "?" : device.isOutput() ? "output" : "input").append(']')
               .append(" id ").append(device.id()).append('\n');
        }
    }

    /** Writes a titled block of label/value facts, or nothing at all when the platform reported none. */
    private static void appendSection(StringBuilder out, String title, Map<String, String> facts) {
        if (facts.isEmpty()) {
            return;
        }
        out.append('\n').append(title).append('\n');
        facts.forEach((label, value) -> append(out, label, value));
    }

    private static String packaging(boolean flatpak) {
        if (flatpak) {
            return "flatpak";
        }
        return StringUtils.isNotBlank(System.getenv("APPIMAGE")) ? "appimage" : "native/installed";
    }

    private static String runtime() {
        var image = System.getProperty("org.graalvm.nativeimage.imagecode");
        return StringUtils.isNotBlank(image) ? "native image" : "JVM " + System.getProperty("java.version");
    }

    private static void append(StringBuilder out, String label, String value) {
        out.append("  ").append(StringUtils.rightPad(label + ':', 24)).append(StringUtils.defaultString(value, "unknown")).append('\n');
    }
}
