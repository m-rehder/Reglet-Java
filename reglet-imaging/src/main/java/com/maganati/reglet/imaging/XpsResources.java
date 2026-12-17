package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.OpcPackageWriter;
import com.maganati.reglet.internal.PngEncoder;
import com.maganati.reglet.pdf.internal.TrueTypeSubsetter;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The images and fonts of an XPS package, each written once as a part: every page reads its fonts and images anew, so they
 * are told apart by their content.
 */
final class XpsResources {
    private record Font(String part, XpsFont font, Set<Integer> glyphs) {}

    private final OpcPackageWriter writer;
    private final Map<String, String> images = new HashMap<>();
    private final Map<Object, Font> fonts = new LinkedHashMap<>();

    /**
     * The digests of the samples and programs a page shows, by their arrays (it shows the same ones many times); cleared
     * after each page, so that the decoded arrays are not kept.
     */
    private final Map<byte[], String> digests = new IdentityHashMap<>();
    private int count;

    XpsResources(OpcPackageWriter writer) {
        this.writer = writer;
    }

    void endPage() {
        digests.clear();
    }

    private String digest(byte[] bytes) {
        return bytes == null ? "-" : digests.computeIfAbsent(bytes, XpsResources::hash);
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new AssertionError(exception);
        }
    }

    /** An image of RGB samples and an alpha plane (a stencil when the samples are missing, in {@code color}). */
    String image(int width, int height, byte[] rgb, byte[] alpha, Rgb color) {
        return images.computeIfAbsent(width + " " + height + " " + digest(rgb) + " " + digest(alpha) + " " + color, key -> {
            var samples = rgb;
            var opacity = alpha;
            if (samples == null) {
                var ink = color == null ? Rgb.BLACK : color;
                var fill = new byte[] {toByte(ink.r()), toByte(ink.g()), toByte(ink.b())};
                samples = new byte[Math.multiplyExact(Math.multiplyExact(width, height), 3)];
                for (var at = 0; at < samples.length; at++) {
                    samples[at] = fill[at % 3];
                }

                opacity = alpha != null ? alpha : new byte[width * height];
            }

            return add(PngEncoder.encode(width, height, 3, samples, opacity));
        });
    }

    /** Pixels the painter drew, as RGBA; the same pixels on several pages (a shading in a header) are one part. */
    String image(int width, int height, byte[] rgba) {
        return images.computeIfAbsent("rgba " + width + " " + height + " " + hash(rgba), key -> add(PngEncoder.encode(width, height, rgba, true)));
    }

    /** The part of a font whose {@code glyphs} a page shows; the fonts are written by {@link #complete}. */
    String font(XpsFont font, Collection<Integer> glyphs) {
        // An installed font is the same object on every page; the PDF's programs are read anew for each page.
        var key = font.standIn() != null ? font.standIn() : digest(font.data());
        var entry = fonts.computeIfAbsent(key, missing -> new Font("/Resources/Fonts/" + ++count + ".ttf", font, new HashSet<>()));
        entry.glyphs.addAll(glyphs);
        return entry.part;
    }

    /**
     * Writes the fonts: the PDF's own programs as they are (the PDF writer subset them already), installed fonts subset to
     * the glyphs the pages show, with their numbers kept.
     */
    void complete() {
        for (var entry : fonts.values()) {
            // shortcut: a stand-in from a TrueType collection that the subsetter refuses is written whole and shows its first face;
            // fall back to outlines for it if such a font turns up.
            var standIn = entry.font.standIn();
            var subset = standIn == null ? null : TrueTypeSubsetter.trySubset(standIn, entry.glyphs);
            writer.addBinaryPart(entry.part.substring(1), subset != null ? subset : entry.font.data());
        }
    }

    private String add(byte[] png) {
        var name = "Resources/Images/" + ++count + ".png";
        writer.addBinaryPart(name, png);
        return "/" + name;
    }

    private static byte toByte(double value) {
        return (byte) (int) NetMath.round(Math.clamp(value, 0.0, 1.0) * 255);
    }
}
