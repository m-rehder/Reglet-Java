package io.github.mrehder.reglet;

import java.util.Objects;

/** Inline placeholder for a document property (DOCPROPERTY), e.g. the title or author. In DOCX/ODT the field is written; the PDF resolves it from {@link DocumentMetadata} (Title, Subject, Author, Keywords, CreateTime or a custom property). */
public final class DocPropertyField extends Inline {
    private final String name;

    /**
     * Creates the field.
     *
     * @throws NullPointerException {@code name} is null
     */
    public DocPropertyField(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    /** Name of the document property (e.g. {@code Title}, {@code Author}). */
    public String name() {
        return name;
    }
}
