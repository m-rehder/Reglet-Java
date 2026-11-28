package com.maganati.reglet.pdf;


/** Options for reading PDF files (phase AD). */
public final class PdfReadOptions implements Cloneable {
    /** The default options. */
    public static final PdfReadOptions DEFAULT = new PdfReadOptions();

    private String password;
    private boolean recoverStructure;
    private boolean recoverFormulas;

    /** Creates options with default values. */
    public PdfReadOptions() {}

    /** User or owner password of an encrypted PDF; without it the empty password is tried. */
    public String password() {
        return password;
    }

    /** Returns a copy with {@link #password()} set. */
    public PdfReadOptions withPassword(String value) {
        PdfReadOptions copy = copy();
        copy.password = value;
        return copy;
    }

    /** Recovers headings, lists, tables, headers/footers and indented paragraphs from the text positions (ADR-0033). */
    public boolean recoverStructure() {
        return recoverStructure;
    }

    /** Returns a copy with {@link #recoverStructure()} set. */
    public PdfReadOptions withRecoverStructure(boolean value) {
        PdfReadOptions copy = copy();
        copy.recoverStructure = value;
        return copy;
    }

    /** With {@link #recoverStructure()}: turns display formulas into {@code Equation} blocks (ADR-0034). */
    public boolean recoverFormulas() {
        return recoverFormulas;
    }

    /** Returns a copy with {@link #recoverFormulas()} set. */
    public PdfReadOptions withRecoverFormulas(boolean value) {
        PdfReadOptions copy = copy();
        copy.recoverFormulas = value;
        return copy;
    }

    private PdfReadOptions copy() {
        try {
            return (PdfReadOptions) clone();
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }
}
