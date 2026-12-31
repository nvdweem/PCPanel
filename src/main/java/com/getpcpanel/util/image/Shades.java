package com.getpcpanel.util.image;

/** Colors made to be read on another background than they were chosen for. */
public final class Shades {
    private Shades() {
    }

    /**
     * The color in the same hue but no lighter than {@code most} (0..1), for text and lines on a light background: what
     * {@code oklch(from <color> min(l, <most>) c h)} is in the UI's style sheets.
     */
    public static int noLighter(int color, double most) {
        var r = linear(color >> 16 & 0xFF);
        var g = linear(color >> 8 & 0xFF);
        var b = linear(color & 0xFF);
        var l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
        var m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
        var s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
        var light = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s;
        if (light <= most) {
            return color;
        }
        var a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s;
        var y = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s;
        l = cube(most + 0.3963377774 * a + 0.2158037573 * y);
        m = cube(most - 0.1055613458 * a - 0.0638541728 * y);
        s = cube(most - 0.0894841775 * a - 1.2914855480 * y);
        return color & 0xFF000000
                | channel(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s) << 16
                | channel(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s) << 8
                | channel(-0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s);
    }

    private static double cube(double value) {
        return value * value * value;
    }

    private static double linear(int channel) {
        var part = channel / 255.0;
        return part <= 0.04045 ? part / 12.92 : Math.pow((part + 0.055) / 1.055, 2.4);
    }

    private static int channel(double linear) {
        var part = Math.clamp(linear, 0, 1);
        return (int) Math.round(255 * (part <= 0.0031308 ? 12.92 * part : 1.055 * Math.pow(part, 1 / 2.4) - 0.055));
    }
}
