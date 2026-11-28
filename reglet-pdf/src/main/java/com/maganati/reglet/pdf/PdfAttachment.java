package com.maganati.reglet.pdf;

import java.util.Objects;

/** An embedded attachment for PDF/A-3 (phase R, R03). */
public final class PdfAttachment implements Cloneable {
    private final String name;
    private final byte[] data;
    private String mimeType = "application/octet-stream";
    private String description;
    private String relationship = "Data";

    /** Creates an attachment with its file name in the PDF and its data. */
    public PdfAttachment(String name, byte[] data) {
        this.name = Objects.requireNonNull(name, "name");
        this.data = Objects.requireNonNull(data, "data").clone();
    }

    /** File name in the PDF (also as a Unicode name). */
    public String name() {
        return name;
    }

    /** The attachment data. */
    public byte[] data() {
        return data.clone();
    }

    byte[] rawData() {
        return data;
    }

    /** MIME type (e.g. {@code text/plain}). */
    public String mimeType() {
        return mimeType;
    }

    /** Returns a copy with {@link #mimeType()} set. */
    public PdfAttachment withMimeType(String value) {
        PdfAttachment copy = copy();
        copy.mimeType = Objects.requireNonNull(value, "mimeType");
        return copy;
    }

    /** Optional description. */
    public String description() {
        return description;
    }

    /** Returns a copy with {@link #description()} set. */
    public PdfAttachment withDescription(String value) {
        PdfAttachment copy = copy();
        copy.description = value;
        return copy;
    }

    /** Relationship to the document (AFRelationship, e.g. {@code Data}, {@code Source}). */
    public String relationship() {
        return relationship;
    }

    /** Returns a copy with {@link #relationship()} set. */
    public PdfAttachment withRelationship(String value) {
        PdfAttachment copy = copy();
        copy.relationship = Objects.requireNonNull(value, "relationship");
        return copy;
    }

    private PdfAttachment copy() {
        try {
            return (PdfAttachment) clone();
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }
}
