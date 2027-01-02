package com.getpcpanel.util.version;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

import com.getpcpanel.util.version.AutoUpdateService.UpdateException;

/**
 * Checks a signed update the way the updaters do, with an example signed by {@code openssl} (its private
 * key is gone). The executable does this when started with {@link #ARG} and says in its exit status whether it worked, so CI
 * finds out when the native image lacks the cryptography or the file options before a release refuses every update, and {@link MacAppUpdater} whether a new version starts at all.
 */
public final class UpdateSelfTest {
    public static final String ARG = "updateselftest";

    private static final String KEY = "MCowBQYDK2VwAyEAe+NWibCV2UvoebKzST740y1jL+PfRUFZOpyJKc3Hmt0=";
    private static final String SIGNATURE = "whtmpiHx0ZR5qkwXxKzeRaDYnrJA3SWcQ/nk8SJuOZfW8fASGDL8EgI/2IbRL0k0jbnE9+eToKWyL/D6eWlCDg==";
    private static final String INSTALLER_NAME = "PCPanel-0.0.1-setup.exe";
    private static final String INSTALLER = "PCPanel update self-test";
    private static final String MANIFEST = """
            {
              "version": "0.0.1",
              "tags": ["v0.0.1"],
              "files": [
                {"name": "PCPanel-0.0.1-setup.exe", "sha256": "e4ebaa3ffb569fe83d3155f61d829a9e42a5fcbf88867258162b3ad1a5e53a75", "size": 24}
              ]
            }
            """;

    private UpdateSelfTest() {
    }

    @SuppressWarnings({ "CallToSystemExit", "UseOfSystemOutOrSystemErr", "CallToPrintStackTrace" })
    public static void main() {
        try {
            run();
            System.out.println("Update self-test OK");
            System.exit(0);
        } catch (Throwable e) { // a class missing from the native image is an Error
            e.printStackTrace();
            System.exit(1);
        }
    }

    static void run() throws IOException {
        var manifest = read(MANIFEST);
        manifest.requireFor(new Version(1, "v0.0.1", "", "v0.0.1", false), Version.SemVer.fromName("0.0.1-SNAPSHOT"));
        checkInstaller(manifest, INSTALLER);
        expectRefusal(() -> read(MANIFEST.replace("0.0.1", "0.0.2")));
        expectRefusal(() -> checkInstaller(manifest, INSTALLER.toUpperCase(Locale.ROOT)));
    }

    private static UpdateManifest read(String manifest) {
        return UpdateManifest.read(manifest.getBytes(StandardCharsets.UTF_8), SIGNATURE.getBytes(StandardCharsets.US_ASCII), List.of(KEY));
    }

    private static void checkInstaller(UpdateManifest manifest, String contents) throws IOException {
        var path = Files.createTempFile("pcpanel-selftest-", ".bin");
        try {
            Files.writeString(path, contents);
            try (var file = UpdateFile.open(path)) {
                file.require(manifest.file(INSTALLER_NAME));
            }
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static void expectRefusal(Check check) throws IOException {
        try {
            check.run();
        } catch (UpdateException e) {
            return;
        }
        throw new IllegalStateException("An altered update was accepted");
    }

    @FunctionalInterface
    private interface Check {
        void run() throws IOException;
    }
}
