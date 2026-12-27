package com.getpcpanel.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What an agent is told about making a good setup, from {@code agent/guidelines.md}: its general part, and of the
 * sections about one kind of device those for the kinds the user has. Such a section's heading ends in the kind, as in
 * {@code ## PCPanel Pro {pcpanel:PCPANEL_PRO}}.
 */
final class AgentGuidelines {
    static final Pattern DEVICE_HEADING = Pattern.compile("(?m)^(## .*?) \\{(\\S+)}$");
    private static final String FILE = "/agent/guidelines.md";

    private AgentGuidelines() {
    }

    static String of(Collection<String> kinds) {
        return Pattern.compile("(?m)^(?=## )").splitAsStream(text()).map(section -> {
            var device = DEVICE_HEADING.matcher(section);
            return !device.find() ? section : kinds.contains(device.group(2)) ? device.replaceFirst("$1") : "";
        }).collect(Collectors.joining()).strip();
    }

    static String text() {
        return text(FILE);
    }

    static String text(String file) {
        try (var in = AgentGuidelines.class.getResourceAsStream(file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n"); // a build on Windows holds the file with CRLF
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
