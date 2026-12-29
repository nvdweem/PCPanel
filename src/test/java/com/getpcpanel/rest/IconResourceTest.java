package com.getpcpanel.rest;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import jakarta.ws.rs.NotFoundException;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.getpcpanel.iconextract.IconServiceLinux;
import com.getpcpanel.util.image.ArgbImage;

class IconResourceTest {
    @TempDir Path dir;

    @ParameterizedTest
    @CsvSource({ "-1,16", "0,16", "32,32", "256,256", "2147483647,256" })
    void theSizeIsClamped(int asked, int used) throws IOException {
        var icon = Files.createFile(dir.resolve("mic.png"));
        var resource = new IconResource();
        resource.iconService = mock(IconServiceLinux.class);
        when(resource.iconService.getIconForFile(eq(used), eq(used), any(File.class))).thenReturn(new ArgbImage(1, 1));

        resource.getIcon(icon.toString(), asked);

        verify(resource.iconService).getIconForFile(eq(used), eq(used), any(File.class));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\\\\host\\share\\x.png", "//host/share/x.png" })
    void networkPathsAreRefused(String path) {
        var resource = new IconResource();
        resource.iconService = mock(IconServiceLinux.class);

        assertThrows(NotFoundException.class, () -> resource.getIcon(path, 32));
        verifyNoInteractions(resource.iconService);
    }
}
