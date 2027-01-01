package com.getpcpanel.integration.volume.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.getpcpanel.device.provider.midi.template.MidiTemplate;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.ControlKind;
import com.getpcpanel.device.provider.midi.template.MidiTemplate.TemplateControl;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Look;
import com.getpcpanel.device.provider.midi.template.TemplatePicture.Shows;
import com.getpcpanel.integration.device.command.CommandShowVirtualDevice.Place;
import com.getpcpanel.integration.volume.overlay.OverlayPlace.Rect;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Input;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Kind;
import com.getpcpanel.integration.volume.overlay.PointerWindow.Point;
import com.getpcpanel.profile.Save;

/** The window's own thread, on a screen of our own. */
class VirtualDeviceWindowTest {
    /** A button that fills the device. */
    private static final MidiTemplate TEMPLATE = new MidiTemplate(1, "t", "T", null, null, null,
            List.of(new TemplateControl("button", ControlKind.button, null, null, List.of(), new MidiTemplate.Rect(0, 0, 100, 50, null))), new MidiTemplate.Layout(100, 100, List.of()),
            null);

    @TempDir Path folder;
    private FakePointerWindow screen;
    private BlockingQueue<String> told;
    private VirtualDeviceWindow sut;
    /** Of each device asked for: open until the window has closed it. */
    private List<CountDownLatch> showing;

    @BeforeEach
    void setUp() {
        screen = new FakePointerWindow();
        told = new LinkedBlockingQueue<>();
        showing = new ArrayList<>();
        sut = new VirtualDeviceWindow(() -> screen, new VirtualDevicePlace(folder));
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        sut.close();
        for (var device : showing) { // closing writes where it was into the folder, which goes after this
            assertTrue(device.await(30, TimeUnit.SECONDS), "the window didn't close");
        }
    }

    @Test
    void opensAroundTheMouseOnItsScreenAndInView() throws Exception {
        screen.mouse = new Point(-640, 500);
        var at = open("one", Place.mouse);
        assertEquals(-640, at.x() + at.width() / 2, 1);
        sut.close();
        assertEquals("hidden", next(screen.told));
        assertEquals("one closed", next(told));

        screen.mouse = new Point(1915, 1035); // the corner by the clock
        at = open("one", Place.mouse);
        assertEquals(1920, at.x() + at.width());
        assertEquals(1040, at.y() + at.height());
    }

    @Test
    void opensInTheMiddleWithoutAMouseOrAPlaceItWasLast() throws Exception {
        screen.mouse = null;
        var at = open("one", Place.mouse);
        assertEquals(960, at.x() + at.width() / 2, 1);
        assertEquals(520, at.y() + at.height() / 2, 1);
        at = open("two", Place.last);
        assertEquals(960, at.x() + at.width() / 2, 1);
        assertEquals("one closed", next(told));
    }

    @Test
    void opensWhereItWasDraggedTo() throws Exception {
        var at = open("midi:virtual:1", Place.middle);
        screen.does(new Input(Kind.down, at.x() + 100, at.y() + 5));
        screen.does(new Input(Kind.move, at.x() + 150, at.y() - 5));
        assertEquals("moved " + (at.x() + 50) + " " + (at.y() - 10), next(screen.told));
        screen.does(new Input(Kind.up, at.x() + 150, at.y() - 5));
        close();
        var again = open("midi:virtual:1", Place.last);
        assertEquals(at.x() + 50, again.x());
        assertEquals(at.y() - 10, again.y());
        assertTrue(Files.exists(folder.resolve("virtual-devices.properties")));
    }

    @Test
    void itsCornerMakesItLargerAndSmallerAndItOpensInThatSizeAgain() throws Exception {
        var at = open("midi:virtual:1", Place.middle);
        var right = at.x() + at.width();
        var bottom = at.y() + at.height();
        drag(right - 8, bottom - 8, right + 92, bottom + 92);
        var larger = shown();
        assertEquals(at.x(), larger.x());
        assertEquals(at.y(), larger.y());
        assertEquals(at.width() + 100, larger.width(), 2, "exactly under the mouse, also in one jump");
        close();
        assertEquals(larger, open("midi:virtual:1", Place.last), "where it was, in its new size");
        close();
        assertEquals(larger.width(), open("midi:virtual:1", Place.middle).width(), "in its new size wherever it opens");
        close();
        assertTrue(open("midi:virtual:1", Place.middle, 0.45f).width() < at.width(), "another size chosen for the action counts again");
    }

    @Test
    void itsCornerKeepsItInView() throws Exception {
        var at = open("one", Place.middle);
        var right = at.x() + at.width();
        var bottom = at.y() + at.height();
        drag(right - 8, bottom - 8, 5000, 5000);
        var largest = shown();
        assertTrue(largest.width() > at.width());
        assertTrue(largest.y() + largest.height() <= 1040 + 2, "down to the taskbar at most: " + largest);
        drag(largest.x() + largest.width() - 8, largest.y() + largest.height() - 8, at.x() - 300, at.y() - 300);
        assertTrue(shown().width() > 100, "never too small to use");
    }

    private void drag(int x, int y, int toX, int toY) {
        screen.does(new Input(Kind.down, x, y));
        screen.does(new Input(Kind.move, toX, toY));
        screen.does(new Input(Kind.up, toX, toY));
    }

    private Rect shown() throws InterruptedException {
        assertEquals("shown", next(screen.told));
        return screen.at;
    }

    @Test
    void whatIsHeldIsLetGoOfWhenItCloses() throws Exception {
        var at = open("one", Place.middle);
        screen.does(new Input(Kind.down, at.x() + at.width() / 2, at.y() + 60));
        assertEquals("one button press", next(told));
        sut.close();
        assertEquals("one button release", next(told));
        assertEquals("one closed", next(told));
    }

    @Test
    void theRightButtonOpensTheControlAndTheCrossClosesIt() throws Exception {
        var at = open("one", Place.middle);
        screen.does(new Input(Kind.menu, at.x() + at.width() / 2, at.y() + 60));
        assertEquals("one opens button", next(told));
        screen.does(new Input(Kind.down, at.x() + at.width() - 10, at.y() + 10));
        assertEquals("one closed", next(told));
        assertEquals("hidden", next(screen.told));
    }

    @Test
    void aSystemWithoutSuchWindowsTellsItIsClosed() throws Exception {
        screen.available = false;
        sut.open(request("one", Place.mouse));
        assertEquals("one closed", next(told));
    }

    @Test
    void aWindowThatFailsIsClosedAndTheNextOneShows() throws Exception {
        screen.fails = true;
        sut.open(request("one", Place.mouse));
        assertEquals("one closed", next(told));
        screen.fails = false;
        while (!screen.told.isEmpty()) {
            screen.told.take();
        }
        assertNotNull(open("one", Place.mouse));
    }

    private void close() throws InterruptedException {
        sut.close();
        assertEquals("hidden", next(screen.told));
        assertEquals("midi:virtual:1 closed", next(told));
    }

    private Rect open(String serial, Place place) throws InterruptedException {
        return open(serial, place, 0.5f);
    }

    private Rect open(String serial, Place place, float size) throws InterruptedException {
        sut.open(request(serial, place, size));
        while (true) {
            var event = next(screen.told);
            if (event.equals("shown")) {
                return screen.at;
            }
        }
    }

    private static String next(BlockingQueue<String> queue) throws InterruptedException {
        var event = queue.poll(30, TimeUnit.SECONDS);
        assertNotNull(event, "nothing happened");
        return event;
    }

    private VirtualDeviceWindow.Request request(String serial, Place place) {
        return request(serial, place, 0.5f);
    }

    private VirtualDeviceWindow.Request request(String serial, Place place, float size) {
        return new VirtualDeviceWindow.Request(new FakeDevice(serial), place, size, null, OverlayColors.ofControls(new Save()), "Segoe UI");
    }

    private final class FakeDevice implements VirtualDeviceWindow.Device {
        private final String serial;
        private final VirtualDeviceHand hand;
        private final CountDownLatch closed = new CountDownLatch(1);
        private final BlockingQueue<String> told = VirtualDeviceWindowTest.this.told;

        FakeDevice(String serial) {
            this.serial = serial;
            showing.add(closed);
            hand = new VirtualDeviceHand((control, gesture, value) -> told.add(serial + " " + control.id() + " " + gesture), control -> 0, System::nanoTime);
        }

        @Override
        public String serial() {
            return serial;
        }

        @Override
        public String name() {
            return serial;
        }

        @Override
        public MidiTemplate template() {
            return TEMPLATE;
        }

        @Override
        public String function() {
            return "normal";
        }

        @Override
        public Look look(OverlayColors colors, VirtualDeviceHand hand) {
            return new Look(Set.of(), Set.of(), Map.of(), colors.bar(), false, new Shows(Map.of(), Map.of(), Map.of(), Set.of()));
        }

        @Override
        public VirtualDeviceHand hand() {
            return hand;
        }

        @Override
        public void open(TemplateControl control) {
            told.add(serial + " opens " + control.id());
        }

        @Override
        public void closed() {
            told.add(serial + " closed");
            closed.countDown();
        }
    }
}
