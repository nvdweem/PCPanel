package com.getpcpanel.integration.media;

import javax.annotation.Nullable;

import com.getpcpanel.integration.keyboard.command.CommandMedia;
import com.getpcpanel.integration.media.MediaPlayback.Status;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;

import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * {@code {{ media.… }}}: whether the media players play. A control with a Media action that names apps goes by the first of
 * them that has a player, like its light.
 */
@ApplicationScoped
public class MediaTemplateNamespace implements TemplateNamespace {
    @Inject
    MediaPlayback playback;

    @Override
    public String name() {
        return "media";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Override
    public Object root(TemplateScope scope) {
        return new Root(playback, scope);
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("Media players: whether something plays")
    public static final class Root {
        private final MediaPlayback playback;
        private final TemplateScope scope;

        Root(MediaPlayback playback, TemplateScope scope) {
            this.playback = playback;
            this.scope = scope;
        }

        @TemplateDoc("Whether a player plays")
        public boolean isPlaying() {
            return status() == Status.playing;
        }

        @TemplateDoc("Whether the player is paused and none plays")
        public boolean isPaused() {
            return status() == Status.paused;
        }

        @TemplateDoc("The app of the player that plays, else of the first player")
        @Nullable
        public String getApp() {
            var current = MediaPlayback.current(playback.sessions());
            return current == null ? null : current.app();
        }

        @Nullable
        private Status status() {
            var commands = scope.commands();
            var apps = commands == null ? java.util.List.<String>of()
                    : commands.getCommand(CommandMedia.class).map(CommandMedia::getApps).orElse(java.util.List.of());
            return MediaPlayback.status(playback.sessions(), apps);
        }
    }
}
