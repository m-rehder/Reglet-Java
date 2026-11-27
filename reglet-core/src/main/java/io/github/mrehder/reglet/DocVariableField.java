package io.github.mrehder.reglet;

import java.util.Objects;

/** inline placeholder for a document variable (DOCVARIABLE). In DOCX/ODT the field is written; the PDF resolves it from {@link DocumentMetadata#variables()}. */
public final class DocVariableField extends Inline {
    private final String name;

    /**
     * Creates the field.
     *
     * @throws NullPointerException {@code name} is null
     */
    public DocVariableField(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    /** Name of the document variable. */
    public String name() {
        return name;
    }
}
