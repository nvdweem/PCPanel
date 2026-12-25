package com.getpcpanel.integration.obs.command;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonTypeName;
import com.getpcpanel.commands.meta.CommandCategory;
import com.getpcpanel.commands.meta.CommandKind;
import com.getpcpanel.commands.meta.CommandMeta;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.getpcpanel.integration.obs.OBS;
import com.getpcpanel.commands.command.ButtonAction;
import com.getpcpanel.commands.command.StateReadable;
import com.getpcpanel.integration.obs.ObsOutput;

import javax.annotation.Nullable;
import com.getpcpanel.util.CdiHelper;

import lombok.Getter;
import lombok.ToString;

/**
 * Performs a no-target OBS control action — start/stop/toggle streaming, recording, virtual camera and
 * replay buffer, pause/resume a recording — via the OBS WebSocket. Each {@link ObsActionType} maps to its OBS request name. Lit while what it
 * starts or toggles runs (a recording pause action: while paused; a stop action: while it runs, so it can be stopped).
 */
@Getter
@ToString(callSuper = true)
@JsonTypeName("obs.action")
@CommandMeta(label = "OBS — stream / record", category = CommandCategory.integration, kinds = {CommandKind.button}, integration = "obs", icon = "film", legacyIds = {"com.getpcpanel.commands.command.CommandObsAction"})
public class CommandObsAction extends CommandObs implements ButtonAction, StateReadable {
    private final ObsActionType action;

    @JsonCreator
    public CommandObsAction(@JsonProperty("action") ObsActionType action) {
        this.action = action;
    }

    @Override
    public void execute() {
        if (action == null) {
            return;
        }
        var obs = CdiHelper.getBean(OBS.class);
        if (obs.isConnected()) {
            obs.performAction(action.getRequestType());
        }
    }

    @Nullable
    @Override
    public Boolean readState(String serial, int control) {
        var obs = CdiHelper.getBean(OBS.class);
        if (action == null || !obs.isConnected()) {
            return null;
        }
        return switch (action) {
            case START_STREAM, STOP_STREAM, TOGGLE_STREAM -> obs.output(ObsOutput.stream).active();
            case START_RECORD, STOP_RECORD, TOGGLE_RECORD -> obs.output(ObsOutput.record).active();
            case TOGGLE_RECORD_PAUSE, PAUSE_RECORD, RESUME_RECORD -> obs.output(ObsOutput.record).active() && obs.output(ObsOutput.record).paused();
            case START_VIRTUAL_CAM, STOP_VIRTUAL_CAM, TOGGLE_VIRTUAL_CAM -> obs.output(ObsOutput.virtualCam).active();
            case START_REPLAY_BUFFER, STOP_REPLAY_BUFFER, TOGGLE_REPLAY_BUFFER -> obs.output(ObsOutput.replayBuffer).active();
            case SAVE_REPLAY_BUFFER -> null;
        };
    }

    @Override
    public String buildLabel() {
        return "OBS: " + (action == null ? "" : action.getLabel());
    }

    /** OBS WebSocket 5 requests that take no request data. */
    @Getter
    public enum ObsActionType {
        START_STREAM("StartStream", "Start streaming"),
        STOP_STREAM("StopStream", "Stop streaming"),
        TOGGLE_STREAM("ToggleStream", "Toggle streaming"),
        START_RECORD("StartRecord", "Start recording"),
        STOP_RECORD("StopRecord", "Stop recording"),
        TOGGLE_RECORD("ToggleRecord", "Toggle recording"),
        TOGGLE_RECORD_PAUSE("ToggleRecordPause", "Toggle recording pause"),
        PAUSE_RECORD("PauseRecord", "Pause recording"),
        RESUME_RECORD("ResumeRecord", "Resume recording"),
        START_VIRTUAL_CAM("StartVirtualCam", "Start virtual camera"),
        STOP_VIRTUAL_CAM("StopVirtualCam", "Stop virtual camera"),
        TOGGLE_VIRTUAL_CAM("ToggleVirtualCam", "Toggle virtual camera"),
        START_REPLAY_BUFFER("StartReplayBuffer", "Start replay buffer"),
        STOP_REPLAY_BUFFER("StopReplayBuffer", "Stop replay buffer"),
        TOGGLE_REPLAY_BUFFER("ToggleReplayBuffer", "Toggle replay buffer"),
        SAVE_REPLAY_BUFFER("SaveReplayBuffer", "Save replay buffer");

        private final String requestType;
        private final String label;

        ObsActionType(String requestType, String label) {
            this.requestType = requestType;
            this.label = label;
        }
    }
}
