package com.getpcpanel.device.provider.deej;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class LineAssemblerTest {
    private final List<String> lines = new ArrayList<>();

    @Test
    void anOverlongLineIsDroppedAndTheNextOneRead() {
        var sut = new LineAssembler(lines::add);

        feed(sut, "1|2\r\n" + "9".repeat(LineAssembler.MAX_LINE + 1));
        feed(sut, "9".repeat(10_000));
        feed(sut, "\n3|4\n" + "5".repeat(LineAssembler.MAX_LINE) + "\n");

        assertEquals(List.of("1|2", "3|4", "5".repeat(LineAssembler.MAX_LINE)), lines);
    }

    @Test
    void aLineWithMoreSlidersThanTheCapIsNoLine() {
        assertNotNull(DeejProtocol.parse("1|".repeat(DeejProtocol.MAX_SLIDERS - 1) + "1"));
        assertNull(DeejProtocol.parse("1|".repeat(DeejProtocol.MAX_SLIDERS) + "1"));
    }

    private static void feed(LineAssembler sut, String text) {
        var bytes = text.getBytes(StandardCharsets.UTF_8);
        sut.accept(bytes, bytes.length);
    }
}
