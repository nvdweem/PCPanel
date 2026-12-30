package com.getpcpanel.profile.setup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.annotation.Nullable;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.profile.setup.dto.PastedActions;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Copied actions. The system's clipboard gets them as text without passwords, since every program can read it; the whole
 * actions stay here, in memory, so a paste of that text is complete, also after the originals were deleted. Text this
 * PCPanel didn't write (from someone else, or from before a restart) is untrusted, as a setup is.
 */
public class ActionClipboard {
    static final int FORMAT_VERSION = 1;
    /** How many copies are kept whole, for one that comes back from a clipboard history. */
    static final int KEPT = 20;
    private static final String FORMAT = "pcpanelActions";
    private static final String ID = "id";
    private static final String ACTIONS = "actions";

    private final ObjectMapper mapper;
    private final ControlReferences references;
    private final RunsThings runsThings;
    private final Map<String, Copy> copies = new LinkedHashMap<>();
    @Nullable private Copy latest;

    /** The whole actions, and the text of them that went out. */
    private record Copy(String serial, JsonNode actions, JsonNode shown) {
    }

    public ActionClipboard(ObjectMapper mapper, ControlReferences references) {
        this.mapper = mapper;
        this.references = references;
        runsThings = new RunsThings(references);
    }

    /** Keeps {@code actions} and answers the text for the system's clipboard. */
    public synchronized String copy(String serial, Commands actions) {
        JsonNode whole = mapper.valueToTree(actions);
        var shared = whole.deepCopy();
        references.toDefaults(shared);
        hideSecrets(shared);
        var id = UUID.randomUUID().toString();
        var text = mapper.createObjectNode();
        text.put(FORMAT, FORMAT_VERSION);
        text.put(ID, id);
        text.set(ACTIONS, shared);
        var written = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(text);
        latest = new Copy(serial, whole, mapper.readTree(written));
        copies.put(id, latest);
        if (copies.size() > KEPT) {
            copies.remove(copies.keySet().iterator().next());
        }
        return written;
    }

    /** The actions of {@code text}, or the ones last copied when it holds none; a control they name stays only on its own device. */
    public synchronized PastedActions paste(String serial, @Nullable String text) {
        var given = read(text);
        var own = given == null ? latest : copies.get(given.path(ID).asString(""));
        if (own == null && given == null) {
            throw new SetupException("There are no copied actions to paste");
        }
        if (own != null && (given == null || own.shown().equals(given))) {
            var actions = own.actions().deepCopy();
            if (!own.serial().equals(serial)) {
                references.toDefaults(actions);
            }
            return new PastedActions(toCommands(actions), List.of(), false);
        }
        var actions = given.path(ACTIONS);
        checkTypes(actions);
        var incomplete = actions.findValue(SetupExporter.HIDDEN) != null;
        SetupImporter.blankHidden(actions);
        references.toDefaults(actions);
        var runs = new ArrayList<String>();
        collectRuns(actions, runs);
        return new PastedActions(toCommands(actions), List.copyOf(runs), incomplete);
    }

    /** The copied actions {@code text} holds; null when it is something else. */
    @Nullable
    private JsonNode read(@Nullable String text) {
        if (text == null || !text.contains(FORMAT)) {
            return null;
        }
        if (text.length() > SetupImporter.MAX_LENGTH) {
            throw new SetupException("The copied actions are too large");
        }
        JsonNode tree;
        try {
            tree = mapper.readTree(text);
        } catch (JacksonException e) {
            return null;
        }
        if (!(tree instanceof ObjectNode) || !tree.has(FORMAT)) {
            return null;
        }
        if (tree.path(FORMAT).asInt(-1) != FORMAT_VERSION || !tree.path(ACTIONS).path("commands").isArray()) {
            throw new SetupException("This version can't read the copied actions");
        }
        return tree;
    }

    private Commands toCommands(JsonNode actions) {
        try {
            return mapper.treeToValue(actions, Commands.class);
        } catch (JacksonException | IllegalArgumentException e) {
            throw new SetupException("The copied actions can't be read");
        }
    }

    private void hideSecrets(JsonNode node) {
        if (node instanceof ObjectNode object && object.has("_type")) {
            var hidden = CommandSecrets.hide(object);
            if (!hidden.isEmpty()) {
                object.set(SetupExporter.HIDDEN, mapper.valueToTree(hidden));
            }
        }
        node.forEach(this::hideSecrets);
    }

    private void checkTypes(JsonNode node) {
        if (node instanceof ObjectNode object && object.has("_type") && !references.isKnownType(object.path("_type").asString(""))) {
            throw new SetupException("The copied actions hold one this version doesn't know");
        }
        node.forEach(this::checkTypes);
    }

    private void collectRuns(JsonNode node, List<String> runs) {
        if (node instanceof ObjectNode object) {
            var run = runsThings.describe(object);
            if (run != null) {
                runs.add(run);
            }
        }
        node.forEach(child -> collectRuns(child, runs));
    }
}
