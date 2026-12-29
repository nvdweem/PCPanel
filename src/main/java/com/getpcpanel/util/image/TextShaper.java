package com.getpcpanel.util.image;

/** Measures and draws text for a {@link PaintedCanvas}, which can't do that itself; each system has its own. Used by one thread. */
public interface TextShaper extends AutoCloseable {
    /**
     * A drawn line of text: per pixel, row by row, how covered it is (0..255). {@code left} and {@code baseline} are where in
     * the picture the text starts and stands.
     */
    record Line(int width, int height, int left, int baseline, byte[] covered) {
    }

    /** The font for what follows, {@code size} pixels high; the system's own when {@code family} is not installed. */
    void setFont(String family, boolean bold, int size);

    int ascent();

    int descent();

    int width(String text);

    Line draw(String text);

    @Override
    void close();

    /** Where no text can be drawn: it takes no room and shows nothing. */
    TextShaper NONE = new TextShaper() {
        @Override
        public void setFont(String family, boolean bold, int size) {
            // nothing to choose
        }

        @Override
        public int ascent() {
            return 0;
        }

        @Override
        public int descent() {
            return 0;
        }

        @Override
        public int width(String text) {
            return 0;
        }

        @Override
        public Line draw(String text) {
            return new Line(0, 0, 0, 0, new byte[0]);
        }

        @Override
        public void close() {
            // nothing held
        }
    };
}
