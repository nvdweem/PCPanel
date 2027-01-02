package com.getpcpanel.util.version;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.commons.io.FileUtils;

import com.getpcpanel.util.version.AutoUpdateService.UpdateException;

import lombok.extern.log4j.Log4j2;

/** The folder an update is prepared in, beside what it replaces so that moving the result into place is one step. */
@Log4j2
final class UpdateStaging {
    static final String PREFIX = ".pcpanel-update-";

    private UpdateStaging() {
    }

    /**
     * A new folder in {@code folder}, where {@code what} is, that only this user can open. Clears what an update that was cut
     * short left there.
     */
    static Path create(Path folder, String what) {
        var leftovers = folder.toFile().listFiles(file -> file.getName().startsWith(PREFIX) && file.isDirectory());
        for (var leftover : leftovers == null ? new File[0] : leftovers) {
            FileUtils.deleteQuietly(leftover);
        }
        try {
            return Files.createTempDirectory(folder, PREFIX);
        } catch (IOException e) {
            log.warn("Could not create a folder in {}", folder, e);
            throw new UpdateException("PCPanel can't write to " + folder + ", where " + what + " is, so it was not updated.");
        }
    }
}
