package com.getpcpanel.util.io;

import com.getpcpanel.util.Util;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Objects;

import org.apache.commons.io.FileUtils;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class ExtractUtil {
    /**
     * Writes the bundled {@code file} into a new folder of this run's own, so what gets loaded from it is what was just
     * written: a file that another program left in the temp folder is never picked up. Both are deleted on exit where the
     * system allows it (Windows keeps a loaded library).
     */
    public File extractAndDeleteOnExit(String file) {
        try {
            var folder = Files.createTempDirectory("pcpanel-").toFile();
            folder.deleteOnExit(); // registered before the file, so deleted after it
            var extracted = new File(folder, file);
            FileUtils.copyURLToFile(Objects.requireNonNull(Util.class.getResource("/" + file)), extracted);
            extracted.deleteOnExit();
            return extracted;
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
