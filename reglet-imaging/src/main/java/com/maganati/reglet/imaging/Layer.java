package com.maganati.reglet.imaging;

/** A tiling pattern's layer: its pixels over the shape's box, nothing elsewhere. */
final class Layer extends PixelSource {
    private final byte[] pixels;
    private final byte[] alpha;
    private final Area area;

    Layer(byte[] pixels, byte[] alpha, Area area) {
        this.pixels = pixels;
        this.alpha = alpha;
        this.area = area;
        bytes = 4L * alpha.length;
    }

    @Override
    int get(int x, int y) {
        var lx = x - area.x();
        var ly = y - area.y();
        if (lx < 0 || ly < 0 || lx >= area.width() || ly >= area.height()) {
            return 0;
        }

        var at = ly * area.width() + lx;
        return (alpha[at] & 0xFF) << 24 | (pixels[at * 3] & 0xFF) << 16 | (pixels[at * 3 + 1] & 0xFF) << 8 | (pixels[at * 3 + 2] & 0xFF);
    }
}
