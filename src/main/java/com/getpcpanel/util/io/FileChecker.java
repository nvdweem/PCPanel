package com.getpcpanel.util.io;

import com.getpcpanel.util.app.ShowMainEvent;
import com.getpcpanel.util.app.AppEvents;
import com.getpcpanel.util.concurrent.AppThreads;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.Nullable;

import lombok.extern.log4j.Log4j2;

@Log4j2
public class FileChecker implements Runnable {
    private static final long POLL_MS = 1_000;
    private static final AtomicBoolean started = new AtomicBoolean(false);
    @SuppressWarnings("StaticNonFinalField") // The instance that holds the single-instance lock, retained across the two lifecycle phases.
    private static volatile FileChecker instance;
    @SuppressWarnings("FieldCanBeLocal") // If this field is local then the lock will be released.
    private RandomAccessFile randomFile;
    private volatile WatchService watcher;
    private volatile boolean stopped;

    // Resolved at call time (runtime), never cached in a static field: a static initializer runs at
    // native-image BUILD time, which would bake in the build machine's user.home (e.g. the CI runner's
    // C:\Users\runneradmin). This is not a bean, so it goes through PcPanelRoot directly (same root the
    // pcpanel.root config property resolves to) rather than reading the config.
    private static File filesRoot() {
        var root = PcPanelRoot.resolve().toFile();
        if (!root.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            root.mkdirs();
        }
        return root;
    }

    private static File reopenFile() {
        return new File(filesRoot(), "reopen.txt");
    }

    private static File lockFile() {
        return new File(filesRoot(), "lock.txt");
    }

    /**
     * Phase 1, before the Quarkus container starts: take the single-instance lock. If another instance
     * already holds it, exit <em>this</em> process immediately — raising the running instance's UI first
     * when {@code userLaunch} says a person started us. This runs before {@code Quarkus.run()} on
     * purpose: the device layer connects to the hardware on the container's {@code StartupEvent}, so a
     * second launch that got as far as booting would open the shared PCPanel and then, on its own
     * shutdown, extinguish the LEDs of the still-running first instance. Exiting here keeps a second
     * launch from ever touching the device.
     *
     * @param userLaunch whether a person started this process (a shortcut, the Start menu, the
     *                   installer) as opposed to the OS starting it at logon — see
     *                   {@link #signalRunningInstance(boolean, File)}.
     */
    public static void ensureSingleInstance(boolean userLaunch) {
        if (started.getAndSet(true)) {
            log.error("Trying to start FileChecker when it is already started.");
            return;
        }

        tryCreateLockFile();
        var checker = new FileChecker();
        instance = checker;
        try {
            if (checker.isDuplicate()) {
                log.warn("Application already running, exiting (userLaunch={}).", userLaunch);
                signalRunningInstanceAndExit(userLaunch);
            }
        } catch (IOException e) {
            log.warn("Unable to determine if the application is already running, pretending it isn't.", e);
        }
    }

    /**
     * Phase 2, after the container is up: start watching for a later relaunch so this (surviving)
     * instance can raise its window. Deferred until CDI is ready because a detected relaunch fires a
     * {@link ShowMainEvent} handled by an {@code @Observes} bean. No-op when {@link #ensureSingleInstance(boolean)}
     * did not run (e.g. the {@code skipfilecheck} arg), so nothing holds the lock and there is nothing to watch.
     */
    public static void startWatching() {
        var checker = instance;
        if (checker == null) {
            return;
        }
        AppThreads.named("File Checker Thread", true, checker).start();
    }

    /**
     * Ends the watch when the app it serves stops, so a dev-mode restart does not leave this app's watcher reacting
     * to relaunches on behalf of a container that is gone. The single-instance lock stays held until the process
     * exits: released any earlier, a relaunch could connect to the panel while this instance is still switching its
     * lights off.
     */
    public static void stopWatching() {
        var checker = instance;
        if (checker == null) {
            return;
        }
        checker.stopped = true;
        closeQuietly(checker.watcher);
    }

    public FileChecker() {
        if (!reopenFile().delete()) {
            log.trace("Unable to delete {}", reopenFile());
        }

        // Raw JVM hook on purpose: FileChecker is created from Main before CDI starts, so it cannot
        // observe the Quarkus ShutdownEvent. The hook only clears the started flag.
        Runtime.getRuntime().addShutdownHook(AppThreads.named("FileChecker shutdown hook", false, () -> started.set(false)));
    }

    private boolean isDuplicate() throws IOException {
        randomFile = new RandomAccessFile(lockFile(), "rw");
        return heldByAnotherProcess(randomFile.getChannel());
    }

    /**
     * Whether another process holds the single-instance lock; takes it otherwise. A lock this process already holds
     * is no duplicate: that is a dev-mode live reload, which runs {@code Main.main()} again in the same JVM (in a new
     * class loader, so with fresh statics) while the previous start's lock is still held. Java refuses a second lock
     * on the file within one process; the reloaded start carries on without one.
     */
    static boolean heldByAnotherProcess(FileChannel channel) throws IOException {
        try {
            return channel.tryLock() == null;
        } catch (OverlappingFileLockException e) {
            log.info("This process already holds the single-instance lock (a dev-mode restart); carrying on.");
            return false;
        }
    }

    private static void signalRunningInstanceAndExit(boolean userLaunch) throws IOException {
        signalRunningInstance(userLaunch, reopenFile());
        //noinspection CallToSystemExit
        System.exit(0);
    }

    /**
     * Tell the already-running instance what this duplicate launch means, by leaving (or withholding)
     * the marker its watcher reacts to.
     *
     * <p>Only a launch the user performed themselves is a "show me the UI" gesture. An autostart launch
     * is the OS starting PCPanel at logon, and a machine can do that twice — two autostart registrations
     * left behind by switching between the plain and the administrator startup option, or Windows
     * restoring the previous session's apps alongside one of them. Treating that second launch as a
     * gesture opens the browser on every boot, which overrides the user's "open in browser when PCPanel
     * starts" preference and looks like that setting is being ignored.
     */
    static void signalRunningInstance(boolean userLaunch, File reopen) throws IOException {
        if (!userLaunch) {
            log.info("Duplicate autostart launch; leaving the running instance's UI closed.");
            return;
        }
        if (!reopen.createNewFile()) {
            log.debug("Unable to create reopen file.");
        }
    }

    private static void tryCreateLockFile() {
        try {
            if (!lockFile().exists()) {
                if (!lockFile().createNewFile()) {
                    log.debug("Unable to create lock file.");
                }
            }
        } catch (IOException e) {
            log.error("Unable to create lock file {}, allowing duplicate instances.", lockFile(), e);
        }
    }

    @Override
    public void run() {
        log.info("File checker started");
        WatchKey watchkey;
        WatchService watcher = null;
        try {
            watcher = FileSystems.getDefault().newWatchService();
            watchkey = reopenFile().getParentFile().toPath().register(watcher, StandardWatchEventKinds.ENTRY_CREATE);
        } catch (IOException e) { // Linux gives a user a limited number of them, which other programs can have used up
            log.info("Looking for a second start every second, as the system can't tell about it: {}", e.getMessage());
            closeQuietly(watcher);
            pollForReopen();
            return;
        }
        this.watcher = watcher;
        if (stopped) { // stopWatching() ran before the service existed
            stopWatching();
        }
        while (started.get() && !stopped) {
            try {
                var key = watcher.take();
                key.reset();
                if (!key.equals(watchkey))
                    continue;
                for (var event : watchkey.pollEvents()) {
                    var file = (Path) event.context();
                    if (file.toString().equals(reopenFile().getName())) {
                        showForSecondStart();
                    }
                }
            } catch (ClosedWatchServiceException e) {
                break; // stopWatching()
            } catch (Exception e) {
                log.error("Error in checking file", e);
            }
        }
        log.info("File Checker ended");
    }

    private void pollForReopen() {
        while (started.get() && !stopped) {
            if (reopenFile().exists()) {
                showForSecondStart();
            }
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static void showForSecondStart() {
        if (!reopenFile().delete()) {
            log.trace("Unable to delete {}", reopenFile());
        }
        // INFO, not DEBUG: together with StartupOnboarding's line this is the only record
        // that the app itself opened the browser, and shipped builds log at INFO.
        log.info("Showing the UI because the user started a second instance");
        AppEvents.fire(new ShowMainEvent());
    }

    private static void closeQuietly(@Nullable WatchService service) {
        if (service != null) {
            try {
                service.close();
            } catch (IOException e) {
                log.debug("Unable to close the relaunch watcher", e);
            }
        }
    }
}
