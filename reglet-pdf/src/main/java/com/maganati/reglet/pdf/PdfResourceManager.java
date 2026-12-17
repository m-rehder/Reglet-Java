package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Manages the resources of a PDF document and assigns stable names ({@code F1}, {@code Im1}, {@code GS1}); equal keys yield the same name. */
final class PdfResourceManager {
    private record Entry(String name, int objectNumber) {}

    private static final Pattern DRAWN = Pattern.compile("/((?:Im|Fm)\\d+)\\s+Do\\b");

    private final List<Entry> fonts = new ArrayList<>();
    private final List<Entry> images = new ArrayList<>();
    private final List<Entry> extGStates = new ArrayList<>();
    private final List<Entry> shadings = new ArrayList<>();
    private final List<Entry> patterns = new ArrayList<>();
    private final Map<String, String> fontNames = new HashMap<>();
    private final Map<String, String> imageNames = new HashMap<>();
    private final Map<String, String> extGStateNames = new HashMap<>();
    private final Map<String, String> shadingNames = new HashMap<>();
    private final Map<String, String> patternNames = new HashMap<>();

    String addFont(String key, int objectNumber) {
        return add(key, objectNumber, fonts, fontNames, "F");
    }

    String addImage(String key, int objectNumber) {
        return add(key, objectNumber, images, imageNames, "Im");
    }

    String addExtGState(String key, int objectNumber) {
        return add(key, objectNumber, extGStates, extGStateNames, "GS");
    }

    String addShading(String key, int objectNumber) {
        return add(key, objectNumber, shadings, shadingNames, "Sh");
    }

    String addPattern(String key, int objectNumber) {
        return add(key, objectNumber, patterns, patternNames, "P");
    }

    /** A form XObject (an SVG transparency group, OF-B07); forms live in the XObject group. */
    String addForm(String key, int objectNumber) {
        return add(key, objectNumber, images, imageNames, "Fm");
    }

    /** Writes the resource dictionary with every resource (for forms and appearance streams). */
    void write(PdfTokenWriter tokens) {
        Objects.requireNonNull(tokens, "tokens");
        write(tokens, images);
    }

    /**
     * Writes the resource dictionary of a page: the resources registered so far, and of the images and forms only those
     * its content draws, so that a page taken out on its own does not carry the pictures of the others.
     */
    // shortcut: a form drawn on the page still points at the shared dictionary with every image; split it if SVG pages get extracted often.
    void writePage(PdfTokenWriter tokens, byte[] content) {
        Objects.requireNonNull(tokens, "tokens");
        Objects.requireNonNull(content, "content");
        if (images.isEmpty()) {
            write(tokens, List.of());
            return;
        }

        Set<String> drawn = new HashSet<>();
        Matcher matcher = DRAWN.matcher(new String(content, StandardCharsets.ISO_8859_1));
        while (matcher.find()) {
            drawn.add(matcher.group(1));
        }
        List<Entry> used = new ArrayList<>();
        for (Entry entry : images) {
            if (drawn.contains(entry.name())) {
                used.add(entry);
            }
        }
        write(tokens, used);
    }

    private void write(PdfTokenWriter tokens, List<Entry> xObjects) {
        tokens.writeDictionary(resources -> {
            writeGroup(resources, "Font", fonts);
            writeGroup(resources, "XObject", xObjects);
            writeGroup(resources, "ExtGState", extGStates);
            writeGroup(resources, "Shading", shadings);
            writeGroup(resources, "Pattern", patterns);
        });
    }

    private static String add(String key, int objectNumber, List<Entry> entries, Map<String, String> names, String prefix) {
        Objects.requireNonNull(key, "key");
        if (key.isEmpty()) {
            throw new IllegalArgumentException("The value cannot be an empty string. (Parameter 'key')");
        }
        String existing = names.get(key);
        if (existing != null) {
            return existing;
        }
        String name = prefix + (entries.size() + 1);
        entries.add(new Entry(name, objectNumber));
        names.put(key, name);
        return name;
    }

    private static void writeGroup(PdfTokenWriter tokens, String groupName, List<Entry> entries) {
        if (entries.isEmpty()) {
            return;
        }
        tokens.writeName(groupName);
        tokens.writeDictionary(group -> {
            for (Entry entry : entries) {
                group.writeName(entry.name());
                group.writeReference(entry.objectNumber());
            }
        });
    }
}
