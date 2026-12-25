package com.getpcpanel.agent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Predicate;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.integration.dialvalue.command.CommandSetDialValue;
import com.getpcpanel.integration.volume.EverythingElse;
import com.getpcpanel.integration.volume.command.CommandVolumeProcess;
import com.getpcpanel.integration.volume.command.CommandVolumeProcessMute;
import com.getpcpanel.integration.volume.platform.AppRef;
import com.getpcpanel.integration.volume.platform.AudioSession;
import com.getpcpanel.integration.volume.platform.ISndCtrl;
import com.getpcpanel.profile.SaveService;

import com.sun.jna.Platform;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Tells an agent which apps an action could do nothing to, as they make no sound now. */
@ApplicationScoped
class AgentSilence {
    @Inject ISndCtrl sndCtrl;
    @Inject SaveService saveService;

    /** A sentence per action naming apps without sound; {@code onControl}: a control holds the level, so an app gets it later. */
    List<String> of(Commands commands, boolean onControl) {
        // macOS has no list of what plays: an app's volume is set through its running process there
        return Platform.isMac() ? List.of() : of(commands, onControl, sndCtrl.getAllSessions());
    }

    List<String> of(Commands commands, boolean onControl, Collection<AudioSession> sessions) {
        var result = new LinkedHashSet<String>();
        for (var command : commands.getCommands()) {
            switch (command) {
                case CommandVolumeProcessMute mute -> {
                    var silent = silent(mute.getProcessName(), mute.getDevice(), sessions);
                    if (!silent.isEmpty()) {
                        result.add(noSound(silent) + ", so App mute had nothing to change: it only works on sound that plays");
                    }
                }
                case CommandVolumeProcess volume -> {
                    var silent = silent(volume.getProcessName(), volume.getDevice(), sessions);
                    var later = silent.stream().filter(app -> onControl && getsLevelLater(app)).toList();
                    var never = silent.stream().filter(app -> !later.contains(app)).toList();
                    if (!later.isEmpty()) {
                        result.add(noSound(later) + "; it gets this level when it starts to play");
                    }
                    if (!never.isEmpty()) {
                        result.add(noSound(never) + ", so no volume was set there");
                    }
                }
                case CommandSetDialValue atLevel -> atLevel.nestedCommands().forEach(nested -> result.addAll(of(nested, false, sessions)));
                default -> { }
            }
        }
        return new ArrayList<>(result);
    }

    private static String noSound(List<String> apps) {
        return "there is no sound of " + String.join(", ", AppRef.labels(apps)) + " now";
    }

    private static List<String> silent(Collection<String> apps, String device, Collection<AudioSession> sessions) {
        Predicate<AudioSession> there = s -> StringUtils.isBlank(device) || "*".equals(device) || device.equals(s.deviceId());
        return apps == null ? List.of() : apps.stream().filter(app -> !EverythingElse.isToken(app) && sessions.stream().noneMatch(s -> there.test(s) && s.matches(app))).toList();
    }

    /** As new sound is treated: by the setting, the other way round for its exceptions; one part of an app always gets its level. */
    private boolean getsLevelLater(String app) {
        var save = saveService.get();
        return AppRef.parse(app).role() != null
                || save.effectiveNewAppsAtDialLevel() != save.getNewAppsAtDialLevelExceptions().stream().anyMatch(app::equalsIgnoreCase);
    }
}
