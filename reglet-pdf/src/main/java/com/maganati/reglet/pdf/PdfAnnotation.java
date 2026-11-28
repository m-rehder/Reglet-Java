package com.maganati.reglet.pdf;

import com.maganati.reglet.Color;
import java.util.Objects;

/** A non-link annotation on a page of the PDF (OF-F01); the position is in points from the lower left corner. */
public final class PdfAnnotation implements Cloneable {
    private PdfAnnotationKind kind = PdfAnnotationKind.TEXT;
    private int page = 1;
    private double x;
    private double y;
    private double width = 18;
    private double height = 18;
    private String content;
    private String author;
    private String subject;
    private Color color;
    private String icon;

    /** Creates a text annotation on page 1. */
    public PdfAnnotation() {}

    /** The kind of the annotation. */
    public PdfAnnotationKind kind() {
        return kind;
    }

    /** Returns a copy with {@link #kind()} set. */
    public PdfAnnotation withKind(PdfAnnotationKind value) {
        PdfAnnotation copy = copy();
        copy.kind = Objects.requireNonNull(value, "kind");
        return copy;
    }

    /** The 1-based page the annotation is placed on. */
    public int page() {
        return page;
    }

    /** Returns a copy with {@link #page()} set. */
    public PdfAnnotation withPage(int value) {
        PdfAnnotation copy = copy();
        copy.page = value;
        return copy;
    }

    /** The horizontal position of the left edge in points. */
    public double x() {
        return x;
    }

    /** Returns a copy with {@link #x()} set. */
    public PdfAnnotation withX(double value) {
        PdfAnnotation copy = copy();
        copy.x = value;
        return copy;
    }

    /** The vertical position of the bottom edge in points. */
    public double y() {
        return y;
    }

    /** Returns a copy with {@link #y()} set. */
    public PdfAnnotation withY(double value) {
        PdfAnnotation copy = copy();
        copy.y = value;
        return copy;
    }

    /** The width of the annotation area in points. Default is 18. */
    public double width() {
        return width;
    }

    /** Returns a copy with {@link #width()} set. */
    public PdfAnnotation withWidth(double value) {
        if (!Double.isFinite(value) || value <= 0) {
            throw new IllegalArgumentException("The width must be positive.");
        }
        PdfAnnotation copy = copy();
        copy.width = value;
        return copy;
    }

    /** The height of the annotation area in points. Default is 18. */
    public double height() {
        return height;
    }

    /** Returns a copy with {@link #height()} set. */
    public PdfAnnotation withHeight(double value) {
        if (!Double.isFinite(value) || value <= 0) {
            throw new IllegalArgumentException("The height must be positive.");
        }
        PdfAnnotation copy = copy();
        copy.height = value;
        return copy;
    }

    /** The text of the annotation ({@code /Contents}); the text of a free text box is drawn on the page. */
    public String content() {
        return content;
    }

    /** Returns a copy with {@link #content()} set. */
    public PdfAnnotation withContent(String value) {
        PdfAnnotation copy = copy();
        copy.content = value;
        return copy;
    }

    /** The author of the annotation ({@code /T}). */
    public String author() {
        return author;
    }

    /** Returns a copy with {@link #author()} set. */
    public PdfAnnotation withAuthor(String value) {
        PdfAnnotation copy = copy();
        copy.author = value;
        return copy;
    }

    /** The subject of the annotation ({@code /Subj}). */
    public String subject() {
        return subject;
    }

    /** Returns a copy with {@link #subject()} set. */
    public PdfAnnotation withSubject(String value) {
        PdfAnnotation copy = copy();
        copy.subject = value;
        return copy;
    }

    /** The colour of the annotation ({@code /C}); null means the viewer default. */
    public Color color() {
        return color;
    }

    /** Returns a copy with {@link #color()} set. */
    public PdfAnnotation withColor(Color value) {
        PdfAnnotation copy = copy();
        copy.color = value;
        return copy;
    }

    /** The icon of a text annotation ({@code /Name}) or the stamp name of a stamp; ignored for the other kinds. */
    public String icon() {
        return icon;
    }

    /** Returns a copy with {@link #icon()} set. */
    public PdfAnnotation withIcon(String value) {
        PdfAnnotation copy = copy();
        copy.icon = value;
        return copy;
    }

    private PdfAnnotation copy() {
        try {
            return (PdfAnnotation) clone();
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }
}
