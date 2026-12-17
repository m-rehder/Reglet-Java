package com.maganati.reglet.imaging;

import com.maganati.reglet.ReadWarning;
import java.util.List;

/**
 * A page drawn as a PNG image.
 *
 * @param png the PNG file: RGB on white, no transparency
 * @param width its width in pixels
 * @param height its height in pixels
 * @param warnings what the page holds and the image leaves out
 */
public record PdfPageImage(byte[] png, int width, int height, List<ReadWarning> warnings) {}
