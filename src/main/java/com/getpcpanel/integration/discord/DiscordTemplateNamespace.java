package com.getpcpanel.integration.discord;

import java.util.LinkedHashMap;
import java.util.List;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.integration.discord.command.CommandDiscordMute;
import com.getpcpanel.integration.discord.command.CommandDiscordUserVolume;
import com.getpcpanel.template.LazyMap;
import com.getpcpanel.template.TemplateDoc;
import com.getpcpanel.template.TemplateNamespace;
import com.getpcpanel.template.TemplateScope;

import dev.niels.discord.model.DiscordVoiceUser;
import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** {@code {{ discord.… }}}: your own voice state and the members of your current voice channel (by username). */
@ApplicationScoped
public class DiscordTemplateNamespace implements TemplateNamespace {
    @Inject
    DiscordService discord;
    @Inject
    DiscordSelection selection;

    @Override
    public String name() {
        return "discord";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Override
    public Object root(TemplateScope scope) {
        return new Root(discord, selection, scope);
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("Discord: your voice state and voice channel members")
    public static final class Root {
        private final DiscordService discord;
        private final DiscordSelection selection;
        private final TemplateScope scope;

        Root(DiscordService discord, DiscordSelection selection, TemplateScope scope) {
            this.discord = discord;
            this.selection = selection;
            this.scope = scope;
        }

        /** The voice channel member this control has selected (the Discord "selected member" actions). */
        @TemplateDoc("The member this control has selected")
        @Nullable
        public UserView getSelected() {
            if (scope.serial() == null || !discord.isAuthenticated()) {
                return null;
            }
            return selection.selected(scope.serial(), scope.control()).map(this::view).orElse(null);
        }

        private UserView view(DiscordVoiceUser user) {
            return UserView.of(user, discord.isSpeaking(user.id()));
        }

        @TemplateDoc("Whether it is connected")
        public boolean isConnected() {
            return discord.isAuthenticated();
        }

        @TemplateDoc("Whether your microphone is muted")
        @Nullable
        public Boolean getSelfMuted() {
            return discord.isAuthenticated() ? discord.getVoiceSettings().mute() : null;
        }

        @TemplateDoc("Whether you are deafened")
        @Nullable
        public Boolean getDeafened() {
            return discord.isAuthenticated() ? discord.getVoiceSettings().deaf() : null;
        }

        @TemplateDoc("Whether you are talking")
        @Nullable
        public Boolean getSelfSpeaking() {
            return discord.isAuthenticated() ? selfSpeaking() : null;
        }

        private boolean selfSpeaking() {
            var self = discord.getSelfUser();
            return self != null && discord.isSpeaking(self.id());
        }

        @TemplateDoc("Whether someone else in your voice channel is talking")
        @Nullable
        public Boolean getSomeoneSpeaking() {
            return discord.isAuthenticated() ? !getSpeakers().isEmpty() : null;
        }

        @TemplateDoc("The names of the others who are talking, by name")
        public List<String> getSpeakers() {
            var self = discord.getSelfUser();
            return !discord.isAuthenticated() ? List.of()
                    : discord.getVoiceUsers().stream().filter(u -> discord.isSpeaking(u.id()) && (self == null || !self.id().equals(u.id())))
                             .map(DiscordVoiceUser::displayName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
        }

        @TemplateDoc("Your input volume, 0–100")
        @Nullable
        public Integer getInputVolume() {
            return discord.isAuthenticated() ? discord.getVoiceSettings().inputVolume() : null;
        }

        @TemplateDoc("Your output volume, 0–200")
        @Nullable
        public Integer getOutputVolume() {
            return discord.isAuthenticated() ? discord.getVoiceSettings().outputVolume() : null;
        }

        @TemplateDoc("Members of your voice channel, by username")
        public LazyMap<UserView> getUser() {
            var users = new LinkedHashMap<String, DiscordVoiceUser>();
            if (discord.isAuthenticated()) {
                discord.getVoiceUsers().forEach(u -> users.put(u.username(), u));
            }
            return LazyMap.of(users, name -> view(users.get(name)));
        }

        /** The member this control's Discord action acts on; your own state for a self mute. */
        @TemplateDoc("What this control acts on")
        @Nullable
        public UserView getTarget() {
            var commands = scope.commands();
            if (commands == null || !discord.isAuthenticated()) {
                return null;
            }
            var username = commands.getCommand(CommandDiscordMute.class).map(CommandDiscordMute::getTarget)
                                   .or(() -> commands.getCommand(CommandDiscordUserVolume.class).map(CommandDiscordUserVolume::getUsername))
                                   .orElse(null);
            if (username == null) {
                return null;
            }
            var self = discord.getSelfUser();
            if (StringUtils.isBlank(username) || CommandDiscordMute.SELF.equals(username) || self != null && username.equals(self.username())) {
                var settings = discord.getVoiceSettings();
                return new UserView(self == null ? "" : self.displayName(), settings.inputVolume(), settings.mute(), selfSpeaking());
            }
            return discord.getVoiceUsers().stream().filter(u -> username.equals(u.username())).findFirst().map(this::view).orElse(null);
        }
    }

    @TemplateData
    @RegisterForReflection
    public record UserView(@TemplateDoc("Display name") String displayName, @TemplateDoc("Volume, 0–200") @Nullable Integer volume, @TemplateDoc("Muted") boolean muted,
                           @TemplateDoc("Whether they are talking") boolean speaking) {
        static UserView of(DiscordVoiceUser user, boolean speaking) {
            return new UserView(user.displayName(), user.volume(), user.mute(), speaking);
        }

        @TemplateDoc("Name, as Discord shows it")
        public String name() {
            return displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }
}
