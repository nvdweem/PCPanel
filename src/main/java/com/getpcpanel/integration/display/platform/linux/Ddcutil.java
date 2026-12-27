package com.getpcpanel.integration.display.platform.linux;

import java.time.Duration;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.util.os.ProcessHelper;

import lombok.extern.log4j.Log4j2;

/** Runs {@code ddcutil}, which talks to monitors over DDC/CI; in the Flatpak it runs on the host through a wrapper. */
@Log4j2
record Ddcutil(ProcessHelper processes) {
    /** {@code detect} probes every I2C bus and {@code capabilities} reads a long reply, waiting out DDC/CI's delays. */
    static final Duration SLOW_TIMEOUT = Duration.ofSeconds(15);
    /** One VCP read or write. */
    static final Duration TIMEOUT = Duration.ofSeconds(4);

    /** The result of a run; null when it failed, after logging why. */
    @Nullable
    ProcessHelper.Result run(Duration timeout, String... args) {
        var command = new String[args.length + 1];
        command[0] = "ddcutil";
        System.arraycopy(args, 0, command, 1, args.length);
        try {
            var result = processes.run(timeout, ProcessHelper.PARSEABLE_OUTPUT, command);
            if (result.succeeded()) {
                return result;
            }
            var output = String.join("\n", result.stderr()) + "\n" + String.join("\n", result.stdout());
            if (StringUtils.containsAnyIgnoreCase(output, "permission denied", "EACCES", "not readable", "not writable")) {
                log.warn("ddcutil cannot open /dev/i2c-*: add your user to the i2c group (sudo usermod -aG i2c $USER) and log in again");
            } else {
                log.debug("ddcutil {} failed ({}): {}", args[0], result.timedOut() ? "timed out" : "exit " + result.exitCode(), output.strip());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("ddcutil {} failed: {}", args[0], e.toString());
        }
        return null;
    }
}
