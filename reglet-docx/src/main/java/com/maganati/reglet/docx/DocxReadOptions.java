package com.maganati.reglet.docx;

import java.util.Objects;

/** Options for the DOCX reader. */
public final class DocxReadOptions implements Cloneable {
    /** Default options. */
    public static final DocxReadOptions DEFAULT = new DocxReadOptions();

    private String password;
    private boolean keepMacros;

    /** Creates options with default values. */
    public DocxReadOptions() {}

    /** The password of an encrypted DOCX (OF-E01). A document without encryption ignores it. */
    public String password() {
        return password;
    }

    /** Returns a copy with {@link #password()} set. */
    public DocxReadOptions withPassword(String value) {
        DocxReadOptions copy = copy();
        copy.password = value;
        return copy;
    }

    /**
     * Keeps the VBA project of a macro-enabled document in {@code DocumentMetadata.macroProject()} (ADR-0028). Off by
     * default: the project is dropped and reported. It is never executed either way.
     */
    public boolean keepMacros() {
        return keepMacros;
    }

    /** Returns a copy with {@link #keepMacros()} set. */
    public DocxReadOptions withKeepMacros(boolean value) {
        DocxReadOptions copy = copy();
        copy.keepMacros = value;
        return copy;
    }

    private DocxReadOptions copy() {
        try {
            return (DocxReadOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DocxReadOptions other && Objects.equals(password, other.password) && keepMacros == other.keepMacros;
    }

    @Override
    public int hashCode() {
        return Objects.hash(password, keepMacros);
    }
}
