package com.getpcpanel.util.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.zip.DeflaterOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@link PngDecoder} reads pictures from anywhere, so what a header or chunk claims must not decide what is allocated. */
class PngDecoderLimitsTest {
    @ParameterizedTest
    @CsvSource({ "1073741824,1", "1,1073741824", "65536,65536", "4097,1", "2147483647,2147483647", "-1,1" })
    void hugeDimensionsAreRefused(int width, int height) throws IOException {
        assertNull(PngDecoder.decode(png(header(width, height), chunk("IDAT", deflate(new byte[16])))));
    }

    @Test
    void theLargestAllowedSideDecodes() throws IOException {
        var image = PngDecoder.decode(png(header(PngDecoder.MAX_DIMENSION, 1),
                chunk("IDAT", deflate(new byte[PngDecoder.MAX_DIMENSION * 4 + 1]))));

        assertNotNull(image);
        assertEquals(PngDecoder.MAX_DIMENSION, image.width());
    }

    @Test
    void pixelDataBeyondTheImageIsNotInflated() throws IOException {
        // 256 MB of zeros for a 1x1 image
        var bomb = new ByteArrayOutputStream();
        try (var out = new DeflaterOutputStream(bomb)) {
            var block = new byte[1 << 20];
            for (var i = 0; i < 256; i++) {
                out.write(block);
            }
        }

        var image = PngDecoder.decode(png(header(1, 1), chunk("IDAT", bomb.toByteArray())));

        assertNotNull(image);
        assertEquals(1, image.width());
    }

    @ParameterizedTest
    @CsvSource({ "IDAT,2147483647", "PLTE,2147483647", "tRNS,1000", "tEXt,2147483647", "IDAT,-1" })
    void aChunkLongerThanTheInputIsRefused(String type, int length) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(length);
        out.writeBytes(type);
        out.writeInt(0);

        assertNull(PngDecoder.decode(png(header(1, 1), bytes.toByteArray())));
    }

    private static byte[] png(byte[]... chunks) throws IOException {
        var out = new ByteArrayOutputStream();
        out.write(new byte[] { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n' });
        for (var chunk : chunks) {
            out.write(chunk);
        }
        return out.toByteArray();
    }

    private static byte[] header(int width, int height) throws IOException {
        var data = new ByteArrayOutputStream();
        var out = new DataOutputStream(data);
        out.writeInt(width);
        out.writeInt(height);
        out.write(new byte[] { 8, 6, 0, 0, 0 });
        return chunk("IHDR", data.toByteArray());
    }

    /** A chunk with a zero checksum, which the decoder skips. */
    private static byte[] chunk(String type, byte[] data) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(data.length);
        out.writeBytes(type);
        out.write(data);
        out.writeInt(0);
        return bytes.toByteArray();
    }

    private static byte[] deflate(byte[] data) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DeflaterOutputStream(bytes)) {
            out.write(data);
        }
        return bytes.toByteArray();
    }
}
