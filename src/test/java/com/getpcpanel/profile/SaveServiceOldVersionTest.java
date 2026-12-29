package com.getpcpanel.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.nio.file.Files;
import java.nio.file.Path;

import jakarta.enterprise.event.Event;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

import com.getpcpanel.AppLikeMapper;
import com.getpcpanel.Json;
import com.getpcpanel.StubBeans;
import com.getpcpanel.device.DeviceHolder;
import com.getpcpanel.template.TemplateSaveMigration;
import com.getpcpanel.util.io.FileUtil;

import io.quarkus.runtime.StartupEvent;

@DisplayName("a save of an earlier version")
@ResourceLock("cdi")
class SaveServiceOldVersionTest {
    @TempDir Path tmp;

    @Test
    @DisplayName("is kept as a backup on load and written in the current format only once the app starts")
    @SuppressWarnings("unchecked")
    void isRewrittenOnStart() throws Exception {
        StubBeans.install();
        var file = tmp.resolve("profiles.json");
        try (var old = SaveServiceOldVersionTest.class.getResourceAsStream("/legacy-saves/profiles-2.0.json")) {
            Files.copy(old, file);
        }
        var before = Files.readString(file);
        var sut = saveService();
        sut.eventBus = mock(Event.class);

        sut.load();
        assertEquals(before, Files.readString(file), "written during the load, when writing an action can ask for the configuration");
        assertEquals(before, Files.readString(tmp.resolve("profiles.json.2_0.bak")));

        sut.onStart(new StartupEvent());
        assertNotEquals(before, Files.readString(file));
        verify(sut.eventBus).fire(any());
    }

    private SaveService saveService() throws Exception {
        var fileUtil = new FileUtil();
        var root = FileUtil.class.getDeclaredField("rootPath");
        root.setAccessible(true);
        root.set(fileUtil, tmp.toString());
        var ensure = FileUtil.class.getDeclaredMethod("ensureRoot");
        ensure.setAccessible(true);
        ensure.invoke(fileUtil);

        var json = new Json();
        var mapper = Json.class.getDeclaredField("mapper");
        mapper.setAccessible(true);
        mapper.set(json, AppLikeMapper.build());

        var sut = new SaveService();
        sut.fileUtil = fileUtil;
        sut.json = json;
        sut.devices = new DeviceHolder();
        sut.templateMigration = new TemplateSaveMigration();
        sut.eventBus = new SaveServiceHistoryTest.NoEvents();
        sut.debouncer = new com.getpcpanel.util.concurrent.Debouncer();
        return sut;
    }
}
