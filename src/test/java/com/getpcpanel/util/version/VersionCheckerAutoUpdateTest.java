package com.getpcpanel.util.version;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;
import com.getpcpanel.util.io.FileUtil;
import com.getpcpanel.util.version.VersionChecker.NewVersionAvailableEvent;

import jakarta.enterprise.event.Event;

class VersionCheckerAutoUpdateTest {
    /** An update that is refused, such as one without a valid signature, is offered as any new version and not tried again. */
    @Test
    @SuppressWarnings("unchecked")
    void aRefusedUpdateBecomesANoticeAndIsTriedOnce(@TempDir Path root) throws Exception {
        var save = new Save();
        save.setAutoUpdate(true);
        var checker = new VersionChecker();
        checker.version = "3.0";
        checker.save = mock(SaveService.class);
        checker.autoUpdate = mock(AutoUpdateService.class);
        checker.fileUtil = mock(FileUtil.class);
        checker.eventBus = mock(Event.class);
        when(checker.save.get()).thenReturn(save);
        when(checker.fileUtil.getFile(any())).thenReturn(root.resolve(VersionChecker.LAST_STARTUP_UPDATE).toFile());
        when(checker.autoUpdate.isSupported()).thenReturn(true);
        when(checker.autoUpdate.updateToLatest()).thenThrow(new AutoUpdateService.UpdateException("not signed"));
        var newer = new Version(1, "v3.1", "", "v3.1", false);

        checker.onNewVersion(newer);
        checker.onNewVersion(newer); // the next start

        verify(checker.autoUpdate, times(1)).updateToLatest();
        verify(checker.eventBus, times(2)).fire(new NewVersionAvailableEvent(newer));
    }
}
