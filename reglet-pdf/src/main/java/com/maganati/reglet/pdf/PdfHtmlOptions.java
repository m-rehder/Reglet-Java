package com.maganati.reglet.pdf;

import java.util.Objects;

/**
 * Options of the paged HTML (ADR-0039): the pages of the PDF writer as HTML, one element per page, drawn as SVG with
 * real text and the embedded fonts as {@code @font-face}.
 */
public final class PdfHtmlOptions implements Cloneable {
    /** The default options. */
    public static final PdfHtmlOptions DEFAULT = new PdfHtmlOptions();

    private HtmlOutput output = HtmlOutput.DOCUMENT;
    private String classPrefix = "reglet-";

    /** Creates options with default values. */
    public PdfHtmlOptions() {}

    /** A complete document (default) or a fragment for a host page. */
    public HtmlOutput output() {
        return output;
    }

    /** Returns a copy with {@link #output()} set. */
    public PdfHtmlOptions withOutput(HtmlOutput value) {
        PdfHtmlOptions copy = copy();
        copy.output = Objects.requireNonNull(value, "output");
        return copy;
    }

    /** The prefix of every class, font family and id (default {@code reglet-}). */
    public String classPrefix() {
        return classPrefix;
    }

    /**
     * Returns a copy with {@link #classPrefix()} set.
     *
     * @throws IllegalArgumentException the prefix is not a letter followed by letters, digits, hyphens or underscores
     */
    public PdfHtmlOptions withClassPrefix(String value) {
        Objects.requireNonNull(value, "classPrefix");
        if (value.isEmpty() || !isAsciiLetter(value.charAt(0)) || !value.chars().allMatch(c -> isAsciiLetter(c) || (c >= '0' && c <= '9') || c == '-' || c == '_')) {
            throw new IllegalArgumentException("The class prefix must start with a letter and contain only letters, digits, '-' and '_'.");
        }
        PdfHtmlOptions copy = copy();
        copy.classPrefix = value;
        return copy;
    }

    private static boolean isAsciiLetter(int c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private PdfHtmlOptions copy() {
        try {
            return (PdfHtmlOptions) clone();
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }
}
