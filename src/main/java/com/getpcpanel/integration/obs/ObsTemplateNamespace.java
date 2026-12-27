package com.getpcpanel.integration.obs;

import java.util.List;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.obs.command.CommandObsMuteSource;
import com.getpcpanel.integration.obs.command.CommandObsSetSourceVolume;
import com.getpcpanel.template.LazyMap;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;

import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** {@code {{ obs.… }}}: OBS connection and the mute state of its audio sources. */
@ApplicationScoped
public class ObsTemplateNamespace implements TemplateNamespace {
    @Inject
    OBS obs;

    @Override
    public String name() {
        return "obs";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Override
    public Object root(TemplateScope scope) {
        return new Root(obs, scope);
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("OBS: connection, recording, streaming, scenes and audio sources")
    public static final class Root {
        private final OBS obs;
        private final TemplateScope scope;

        Root(OBS obs, TemplateScope scope) {
            this.obs = obs;
            this.scope = scope;
        }

        @TemplateDoc("Whether it is connected")
        public boolean isConnected() {
            return obs.isConnected();
        }

        @TemplateDoc("Whether it records (also while the recording is paused)")
        public boolean isRecording() {
            return obs.output(ObsOutput.record).active();
        }

        @TemplateDoc("Whether the recording is paused")
        public boolean isRecordingPaused() {
            var state = obs.output(ObsOutput.record);
            return state.active() && state.paused();
        }

        @TemplateDoc("Whether it streams")
        public boolean isStreaming() {
            return obs.output(ObsOutput.stream).active();
        }

        @TemplateDoc("Whether the virtual camera is on")
        public boolean isVirtualCam() {
            return obs.output(ObsOutput.virtualCam).active();
        }

        @TemplateDoc("Whether the replay buffer is on")
        public boolean isReplayBuffer() {
            return obs.output(ObsOutput.replayBuffer).active();
        }

        @TemplateDoc("How long it has recorded, such as 1:02:03")
        @Nullable
        public String getRecordingTime() {
            return obs.runTime(ObsOutput.record);
        }

        @TemplateDoc("How long it has streamed, such as 1:02:03")
        @Nullable
        public String getStreamingTime() {
            return obs.runTime(ObsOutput.stream);
        }

        @TemplateDoc("The scene it shows")
        @Nullable
        public String getScene() {
            return obs.scene();
        }

        @TemplateDoc("Its scenes")
        public List<String> getScenes() {
            return obs.scenes();
        }

        @TemplateDoc("Audio sources, by name")
        public LazyMap<SourceView> getSource() {
            var sources = obs.getSourcesWithMuteState();
            return LazyMap.of(sources, name -> view(name, sources.get(name)));
        }

        /** The source this control's OBS volume or mute action acts on. */
        @TemplateDoc("What this control acts on")
        @Nullable
        public SourceView getTarget() {
            var commands = scope.commands();
            if (commands == null) {
                return null;
            }
            var name = commands.getCommand(CommandObsSetSourceVolume.class).map(CommandObsSetSourceVolume::getSourceName)
                               .or(() -> commands.getCommand(CommandObsMuteSource.class).map(CommandObsMuteSource::getSource))
                               .orElse(null);
            if (StringUtils.isBlank(name)) {
                return null;
            }
            for (var entry : obs.getSourcesWithMuteState().entrySet()) {
                if (StringUtils.equalsIgnoreCase(name, entry.getKey())) {
                    return view(entry.getKey(), entry.getValue());
                }
            }
            return view(name, null);
        }

        private SourceView view(String name, @Nullable Boolean muted) {
            return new SourceView(name, muted, obs.sourceVolume(name));
        }
    }

    @TemplateData
    @RegisterForReflection
    public record SourceView(@TemplateDoc("Name") String name, @TemplateDoc("Muted") @Nullable Boolean muted,
                             @TemplateDoc("Volume, 0–100") @Nullable Integer volume) {
        @Override
        public String toString() {
            return name;
        }
    }
}
