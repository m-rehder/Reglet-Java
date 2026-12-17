package com.maganati.reglet.imaging;

/** A JPEG 2000 image as the painter takes it: 8 bits a component, interleaved, and its alpha or null. */
record JpxSamples(byte[] data, int width, int height, int components, byte[] alpha) {
    /**
     * Reads it as poppler does (JPXStream): more bits rounded down by their top bits (OpenJPEG's {@code adjustComp}),
     * fewer shifted up, signed ones offset by half the first component's range, palette indices as they are. A fourth
     * component of an sRGB or sYCC image, the second of two and the last of more than four is alpha, which poppler's
     * Splash drops; with {@code /SMaskInData} it is the soft mask here. Unlike poppler, components of a smaller size are
     * spread over the first's (poppler draws no image) and sYCC is converted to RGB.
     */
    static JpxSamples of(JpxImage image, boolean indexed, boolean withAlpha) {
        var components = image.components();
        var first = components[0];
        var hasAlpha = ((image.colorSpace() == 16 || image.colorSpace() == 18) && components.length == 4) || components.length == 2 || components.length > 4;
        var count = !hasAlpha ? components.length : components.length == 2 ? 1 : components.length == 4 ? 3 : 4;
        if (count == 3 && image.colorSpace() == 18 && !indexed) {
            components = components.clone();
            System.arraycopy(sycc(components), 0, components, 0, 3);
        }

        var width = first.width();
        var height = first.height();
        var data = new byte[Math.multiplyExact(Math.multiplyExact(width, height), count)];
        var alpha = hasAlpha && withAlpha ? new byte[width * height] : null;
        for (var y = 0; y < height; y++) {
            for (var x = 0; x < width; x++) {
                var pixel = y * width + x;
                for (var component = 0; component < count; component++) {
                    data[pixel * count + component] = (byte) sample(components[component], first, indexed, x, y);
                }

                if (alpha != null) {
                    alpha[pixel] = (byte) sample(components[components.length - 1], first, indexed, x, y);
                }
            }
        }

        return new JpxSamples(data, width, height, count, alpha);
    }

    /** The component's sample over a pixel of the first, when it is smaller. */
    private static int sample(JpxComponent component, JpxComponent first, boolean indexed, int x, int y) {
        var cx = component.width() == first.width() ? x : Math.min((int) ((long) x * first.dx() / component.dx()), component.width() - 1);
        var cy = component.height() == first.height() ? y : Math.min((int) ((long) y * first.dy() / component.dy()), component.height() - 1);
        var value = component.data()[cy * component.width() + cx];
        if (!indexed) {
            value += component.signed() ? 1 << (first.precision() - 1) : 0;
            if (component.precision() > 8) {
                var adjust = component.precision() - 8;
                value = (value >> adjust) + (value >> (adjust - 1)) % 2;
            } else if (component.precision() < 8) {
                value <<= 8 - component.precision();
            }
        }

        return Math.min(value, 255);
    }

    /** sYCC converted to RGB as OpenJPEG's tools convert it (colour.c, without upsampling). */
    private static JpxComponent[] sycc(JpxComponent[] components) {
        var luma = components[0];
        var blue = components[1];
        var red = components[2];
        var offset = 1 << (luma.precision() - 1);
        var top = (1 << luma.precision()) - 1;
        var r = new int[luma.data().length];
        var g = new int[r.length];
        var b = new int[r.length];
        for (var y = 0; y < luma.height(); y++) {
            for (var x = 0; x < luma.width(); x++) {
                var index = y * luma.width() + x;
                var cb = blue.data()[Math.min(y * luma.dy() / blue.dy(), blue.height() - 1) * blue.width() + Math.min(x * luma.dx() / blue.dx(), blue.width() - 1)] - offset;
                var cr = red.data()[Math.min(y * luma.dy() / red.dy(), red.height() - 1) * red.width() + Math.min(x * luma.dx() / red.dx(), red.width() - 1)] - offset;
                var value = luma.data()[index];
                r[index] = Math.clamp(value + (int) (1.402f * cr), 0, top);
                g[index] = Math.clamp(value - (int) (0.344f * cb + 0.714f * cr), 0, top);
                b[index] = Math.clamp(value + (int) (1.772f * cb), 0, top);
            }
        }

        return new JpxComponent[] {like(luma, r), like(luma, g), like(luma, b)};
    }

    private static JpxComponent like(JpxComponent luma, int[] data) {
        return new JpxComponent(luma.width(), luma.height(), luma.dx(), luma.dy(), luma.precision(), false, data);
    }
}
