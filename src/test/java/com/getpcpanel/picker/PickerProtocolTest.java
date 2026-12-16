package com.getpcpanel.picker;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.getpcpanel.util.image.ArgbImage;

class PickerProtocolTest {
    private static final PickerModel MODEL = new PickerModel("Choose\nan app", "Turn the dial", List.of(
            new PickerModel.Item("Spotify", "Playing", true),
            new PickerModel.Item("Tab\there", "", false)), 1);

    @Test
    void aModelSurvivesTheTrip() throws Exception {
        var text = String.join("\n", PickerProtocol.encode(MODEL)) + "\n";
        var read = PickerProtocol.readModel(new BufferedReader(new StringReader(text)));
        assertEquals(new PickerModel("Choose an app", "Turn the dial", List.of(
                new PickerModel.Item("Spotify", "Playing", true),
                new PickerModel.Item("Tab here", "", false)), 1), read);
    }

    @Test
    void noShowLineIsNoModel() throws Exception {
        assertNull(PickerProtocol.readModel(new BufferedReader(new StringReader("title x\nitem - a\t\n"))));
    }

    @Test
    void theHighlightStaysOnARow() {
        assertEquals(1, new PickerModel("", "", List.of(new PickerModel.Item("a", "", false), new PickerModel.Item("b", "", false)), 7).highlight());
        assertEquals(-1, new PickerModel("", "", List.of(), 0).highlight());
    }

    @Test
    void theWindowGetsItsCommandsAndReportsOnce() throws Exception {
        var input = String.join("\n", PickerProtocol.encode(MODEL)) + "\nhighlight 0\nclose\n";
        var out = new ByteArrayOutputStream();
        var backend = new FakeBackend();
        var status = PickerMain.run(new BufferedReader(new StringReader(input)), new PrintStream(out, true, StandardCharsets.UTF_8), () -> backend);
        assertEquals(0, status);
        assertEquals(List.of("highlight 0", "close"), backend.calls);
        assertEquals("chosen 1\n", out.toString(StandardCharsets.UTF_8).replace("\r", ""));
    }

    @Test
    void anIconSurvivesTheTrip() {
        var image = new ArgbImage(2, 1, new int[] { 0xFF102030, 0x80FFFFFF });
        var line = PickerProtocol.icon(3, image);
        assertEquals(PickerProtocol.ICON, PickerProtocol.command(line));
        var icon = PickerProtocol.icon(PickerProtocol.argument(line));
        assertNotNull(icon);
        assertEquals(3, icon.row());
        assertArrayEquals(image.argb(), icon.image().argb());
    }

    @Test
    void aTraceLineTurnsTracingOn() throws Exception {
        try {
            PickerProtocol.readModel(new BufferedReader(new StringReader("trace\ntitle T\nshow 0\n")));
            assertTrue(PickerTrace.on());
        } finally {
            PickerTrace.set(false, PickerMain::log);
        }
    }

    @Test
    void anUnreadableIconIsNone() {
        assertNull(PickerProtocol.icon("3 not-a-png"));
        assertNull(PickerProtocol.icon("x"));
    }

    /** Chooses its highlighted row once the application closes it, and then reports a cancel that must be dropped. */
    private static final class FakeBackend implements PickerBackend {
        private final List<String> calls = new ArrayList<>();
        private final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public int run(PickerModel model, PickerListener listener) {
            try {
                closed.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            listener.chosen(model.highlight());
            listener.cancelled();
            return 0;
        }

        @Override
        public synchronized void highlight(int index) {
            calls.add("highlight " + index);
        }

        @Override
        public synchronized void close() {
            if (calls.isEmpty() || !calls.getLast().equals("close")) {
                calls.add("close");
            }
            closed.countDown();
        }
    }
}
