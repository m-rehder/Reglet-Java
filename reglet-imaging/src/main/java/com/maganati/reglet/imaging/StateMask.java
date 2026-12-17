package com.maganati.reglet.imaging;

/** A soft mask of the graphics state over the page: its values within a box, {@code fill} outside it. */
record StateMask(Area area, byte[] data, int fill) {
    int at(int x, int y) {
        return x >= area.x() && x < area.x() + area.width() && y >= area.y() && y < area.y() + area.height()
            ? data[(y - area.y()) * area.width() + (x - area.x())] & 0xFF : fill;
    }
}
