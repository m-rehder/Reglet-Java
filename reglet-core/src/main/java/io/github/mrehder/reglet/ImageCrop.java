package io.github.mrehder.reglet;

/**
 * Cropping of an image (phase AA, AA02): the fraction cut off on each side (0 to 0.5 of the image size).
 */
public record ImageCrop(double left, double top, double right, double bottom) {
    /** No cropping. */
    public static final ImageCrop NONE = new ImageCrop(0, 0, 0, 0);

    /** Whether nothing is cropped. */
    public boolean isEmpty() {
        return left == 0 && top == 0 && right == 0 && bottom == 0;
    }
}
