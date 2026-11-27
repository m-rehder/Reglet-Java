package io.github.mrehder.reglet.internal;

/** Pixel dimensions and resolution of an image (0 DPI = not specified). Internal API. */
public record ImageMetadata(int pixelWidth, int pixelHeight, double dpiX, double dpiY, int components) {
    public ImageMetadata(int pixelWidth, int pixelHeight, double dpiX, double dpiY) {
        this(pixelWidth, pixelHeight, dpiX, dpiY, 0);
    }
}
