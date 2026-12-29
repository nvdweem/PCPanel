package com.getpcpanel.util.image;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PaintedCanvasTest {
    private static final int RED = 0xFFFF0000;

    /** Text as a block: each letter 2 pixels wide, 3 above the baseline and 1 below, in a picture with a pixel around it. */
    private static final TextShaper BLOCKS = new TextShaper() {
        @Override
        public void setFont(String family, boolean bold, int size) {
            // one size
        }

        @Override
        public int ascent() {
            return 3;
        }

        @Override
        public int descent() {
            return 1;
        }

        @Override
        public int width(String text) {
            return 2 * text.length();
        }

        @Override
        public Line draw(String text) {
            var width = width(text) + 2;
            var covered = new byte[width * 6];
            for (var y = 1; y < 5; y++) {
                for (var x = 1; x < width - 1; x++) {
                    covered[y * width + x] = (byte) 0xFF;
                }
            }
            return new Line(width, 6, 1, 4, covered);
        }

        @Override
        public void close() {
            // nothing held
        }
    };

    private static PaintedCanvas canvas() {
        return new PaintedCanvas(20, 20, BLOCKS);
    }

    @Test
    void aShapeCoversTheAreaBetweenItsEdges() {
        var canvas = canvas();
        canvas.fillRoundRect(2, 3, 5, 4, 0, RED);
        var image = canvas.toImage();
        assertEquals(RED, image.getRGB(2, 3));
        assertEquals(RED, image.getRGB(6, 6));
        assertEquals(0, image.getRGB(7, 6));
        assertEquals(0, image.getRGB(6, 7));
    }

    @Test
    void aGradientRunsFromOneColorToTheOther() {
        var canvas = canvas();
        canvas.fillRoundRect(0, 0, 20, 20, 0, 5, 0, 0xFF000000, 15, 0, 0xFFFFFFFF);
        var image = canvas.toImage();
        assertEquals(0xFF000000, image.getRGB(2, 10), "before its start");
        assertEquals(0xFFFFFFFF, image.getRGB(17, 10), "past its end");
        assertEquals(0x80, image.getRGB(10, 10) & 0xFF, 14, "halfway");
    }

    @Test
    void drawsOnlyInsideTheClip() {
        var canvas = canvas();
        canvas.clip(5, 5, 4, 4);
        canvas.fillRoundRect(0, 0, 20, 20, 0, RED);
        canvas.resetClip();
        var image = canvas.toImage();
        assertEquals(RED, image.getRGB(5, 5));
        assertEquals(RED, image.getRGB(8, 8));
        assertEquals(0, image.getRGB(4, 5));
        assertEquals(0, image.getRGB(9, 8));
    }

    @Test
    void textStandsOnItsBaseline() {
        var canvas = canvas();
        canvas.drawString("ab", 6, 10, RED);
        var image = canvas.toImage();
        assertEquals(RED, image.getRGB(6, 7), "3 above the baseline");
        assertEquals(RED, image.getRGB(9, 10), "1 below it");
        assertEquals(0, image.getRGB(5, 8));
        assertEquals(0, image.getRGB(10, 8));
        assertEquals(0, image.getRGB(6, 11));
    }

    @Test
    void aWindowGetsPremultipliedColors() {
        var canvas = canvas();
        canvas.fillRoundRect(0, 0, 20, 20, 0, 0x80FF8000);
        assertEquals(0x80804000, canvas.premultiplied()[0]);
    }

    @Test
    void anImageIsScaledToItsRectangle() {
        var canvas = canvas();
        canvas.drawImage(new ArgbImage(2, 1, new int[] { RED, 0xFF0000FF }), 4, 4, 8, 8);
        var image = canvas.toImage();
        assertEquals(RED, image.getRGB(4, 4));
        assertEquals(0xFF0000FF, image.getRGB(11, 11));
        assertEquals(0, image.getRGB(12, 11));
    }

    @Test
    void morePixelsToAUnitDrawTheSamePictureLarger() {
        var canvas = new PaintedCanvas(20, 10, 2, BLOCKS);
        canvas.fillRoundRect(2, 3, 5, 4, 0, RED);
        canvas.drawImage(new ArgbImage(1, 1, new int[] { 0xFF0000FF }), 10, 0, 3, 3);
        var image = canvas.toImage();
        assertEquals(20, canvas.width());
        assertEquals(40, canvas.pixelWidth());
        assertEquals(20, canvas.pixelHeight());
        assertEquals(800, canvas.premultiplied().length);
        assertEquals(RED, image.getRGB(4, 6));
        assertEquals(RED, image.getRGB(13, 13));
        assertEquals(0, image.getRGB(14, 13));
        assertEquals(0xFF0000FF, image.getRGB(25, 5));
        assertEquals(0, image.getRGB(26, 5));
    }

    @Test
    void textIsMeasuredInUnitsAndDrawnInPixels() {
        var canvas = new PaintedCanvas(20, 20, 2, BLOCKS);
        assertEquals(3, canvas.stringWidth("abc"), "6 pixels wide");
        canvas.drawString("ab", 6, 10, RED);
        var image = canvas.toImage();
        assertEquals(RED, image.getRGB(12, 17), "3 pixels above the baseline");
        assertEquals(0, image.getRGB(11, 17));
        assertEquals(0, image.getRGB(12, 21));
    }
}
