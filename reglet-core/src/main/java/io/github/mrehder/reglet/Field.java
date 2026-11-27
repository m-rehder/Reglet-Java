package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;

/**
 * A field with a field code, for example {@code SEQ Figure \* ARABIC}, {@code IF} or
 * {@code MERGEFIELD Name}. The typed fields ({@link PageNumberField}, {@link DateField},
 * {@link DocPropertyField}, …) cover the common cases; this type carries every other field code.
 *
 * <p>DOCX writes the field code, so the application calculates it. ODF has no element for a general
 * field, therefore the ODT writer keeps the cached result as text and reports the field. The PDF
 * renders the cached result; a field without a result is reported and not drawn.
 */
public final class Field extends Inline {
    private final String instruction;
    private final String result;

    /** Creates a field without cached result. */
    public Field(String instruction) {
        this(instruction, null);
    }

    /**
     * Creates a field.
     *
     * @param instruction the field code without the surrounding braces
     * @param result the cached result of the field, or {@code null}
     * @throws IllegalArgumentException the field code is empty
     */
    public Field(String instruction, String result) {
        this.instruction = Guard.notBlank(instruction, "instruction");
        this.result = result;
    }

    /** The field code without the surrounding braces. */
    public String instruction() {
        return instruction;
    }

    /**
     * The cached result of the field: the text that an application shows until it calculates the
     * field. Null means that the field has no result.
     */
    public String result() {
        return result;
    }
}
