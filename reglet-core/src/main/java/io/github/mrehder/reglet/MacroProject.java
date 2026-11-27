package io.github.mrehder.reglet;

import java.util.Arrays;

/**
 * The VBA project of a macro-enabled document (DOCX {@code word/vbaProject.bin}), carried as opaque
 * bytes (ADR-0028). The library never runs, parses or changes it. Only DOCX stores it; ODT and PDF
 * ignore it.
 */
public final class MacroProject {
    private final byte[] data;

    /**
     * Creates the project from its bytes; the value is copied.
     *
     * @throws IllegalArgumentException the data is empty
     */
    public MacroProject(byte[] data) {
        if (data.length == 0) {
            throw new IllegalArgumentException("The macro project must not be empty.");
        }
        this.data = data.clone();
    }

    /** A copy of the bytes of the project. */
    public byte[] data() {
        return data.clone();
    }

    @Override
    public boolean equals(Object obj) {
        // C# record over ReadOnlyMemory compares the buffer reference; content equality is the useful Java form.
        return obj instanceof MacroProject other && Arrays.equals(data, other.data);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(data);
    }
}
