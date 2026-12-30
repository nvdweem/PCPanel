package com.getpcpanel.device.feedback;

import java.util.List;

/**
 * What a display shows, as the device shows it: its lines of characters, each cut or padded to the width of the display, or
 * the digits of a 7-segment display.
 *
 * @param digits the lit segments of each digit, left to right: bit 0 is a, bit 6 is g, bit 7 the decimal point, bit 8 a colon
 */
public record ShownText(List<String> lines, List<Integer> digits) {
}
