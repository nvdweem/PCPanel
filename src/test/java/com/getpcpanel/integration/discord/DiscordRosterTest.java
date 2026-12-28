package com.getpcpanel.integration.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.discord.dto.DiscordSeenUser;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

import dev.niels.discord.model.DiscordUser;
import dev.niels.discord.model.DiscordVoiceUser;

/** Who stays known from the voice channels you were in. */
class DiscordRosterTest {
    private Save save;
    private DiscordService service;
    private List<DiscordVoiceUser> channel;

    @BeforeEach
    void setUp() {
        save = new Save();
        channel = List.of();
        var saves = mock(SaveService.class);
        when(saves.get()).thenReturn(save);
        service = new DiscordService(saves) {
            @Override
            public DiscordUser getSelfUser() {
                return new DiscordUser("me", "me", "Me");
            }

            @Override
            public Collection<DiscordVoiceUser> getVoiceUsers() {
                return channel;
            }

            @Override
            public CompletableFuture<List<DiscordUser>> getRelationships() {
                return CompletableFuture.completedFuture(List.of(new DiscordUser("u3", "user3", "User 3")));
            }
        };
    }

    private static DiscordVoiceUser user(String id) {
        return new DiscordVoiceUser(id, id.replace("u", "user"), null, id, 100, false);
    }

    private static List<DiscordVoiceUser> users(int count) {
        return IntStream.range(0, count).mapToObj(i -> user("u" + i)).toList();
    }

    private List<String> known() {
        return save.getDiscordSeenUsers().stream().map(DiscordSeenUser::id).toList();
    }

    @Test
    void everyoneInASmallChannelStaysKnownButNotYourself() {
        service.voiceUsersChanged(List.of(user("me"), user("u1"), user("u2")));
        assertEquals(List.of("u1", "u2"), known());
        service.voiceUsersChanged(List.of());
        assertEquals(List.of("u1", "u2"), known());
    }

    @Test
    void ofABusyChannelOnlyFriendsStayKnown() {
        channel = users(DiscordService.SMALL_CHANNEL + 1);
        service.voiceUsersChanged(channel);
        assertEquals(List.of(), known());
        service.loadFriends().join();
        assertEquals(List.of("u3"), known());
    }

    @Test
    void theRosterHasAnEnd() {
        for (var i = 0; i < 120; i++) {
            service.voiceUsersChanged(List.of(user("u" + i)));
        }
        assertEquals(100, known().size());
        assertEquals("u119", known().getLast());
    }

    @Test
    void aVolumeSendsItsMuteFirstAndOnlyWhenItDiffers() {
        var sent = new java.util.ArrayList<String>();
        var saves = mock(SaveService.class);
        when(saves.get()).thenReturn(save);
        var muting = new DiscordService(saves) {
            @Override public Collection<DiscordVoiceUser> getVoiceUsers() {
                return List.of(new DiscordVoiceUser("u1", "user1", null, "u1", 100, sent.contains("mute true")));
            }

            @Override public DiscordUser getSelfUser() {
                return new DiscordUser("me", "me", "Me");
            }

            @Override public void setUserMute(String id, boolean mute) {
                sent.add("mute " + mute);
            }

            @Override public void setUserVolume(String id, float volume) {
                sent.add("volume " + volume);
            }
        };
        muting.applyMemberVolume("u1", 0, true);
        muting.applyMemberVolume("u1", 0, true);
        muting.applyMemberVolume("u1", 0.5f, null);
        muting.applyMemberVolume("u1", 0.5f, false);
        assertEquals(List.of("mute true", "volume 0.0", "volume 0.0", "volume 100.0", "mute false", "volume 100.0"), sent);
    }
}
