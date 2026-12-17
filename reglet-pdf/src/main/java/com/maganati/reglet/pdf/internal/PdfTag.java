package com.maganati.reglet.pdf.internal;

/**
 * A structure element described before anything is drawn for it (the tagged PDF of the CSS layout): the structure tree makes
 * the element when content is first drawn for it or for an element inside it, and orders the kids of an element by their
 * keys, the order of the document, whatever order the drawings come in. Tags are told apart by reference.
 *
 * @param parent the element it stands in; null for the document
 * @param role the standard structure type ({@code P}, {@code H1}, {@code Table}, {@code Link}, ...)
 * @param key its place in the document: kids are ordered by it
 * @param alt the alternate text (a figure's), or null
 * @param scope the scope of a header cell ({@code Column}, {@code Row}), or null
 */
public record PdfTag(PdfTag parent, String role, long key, String alt, String scope) {
    public PdfTag(PdfTag parent, String role, long key) {
        this(parent, role, key, null, null);
    }
}
