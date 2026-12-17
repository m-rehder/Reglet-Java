package com.maganati.reglet.imaging;

/** Clip coverage for the pixels of a box; outside it nothing is visible. */
record ClipMask(int x, int y, int width, int height, byte[] data) {
    int at(int px, int py) {
        return px >= x && px < x + width && py >= y && py < y + height ? data[(py - y) * width + (px - x)] & 0xFF : 0;
    }
}
