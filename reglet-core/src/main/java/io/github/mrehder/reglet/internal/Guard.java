package io.github.mrehder.reglet.internal;

import java.util.Objects;

/** Argument checks with the semantics of the .NET {@code ThrowIf…} helpers. Internal API. */
public final class Guard {
    private Guard() {}

    /**
     * C# {@code ArgumentException.ThrowIfNullOrWhiteSpace}: null throws {@link NullPointerException},
     * empty or whitespace-only text throws {@link IllegalArgumentException}.
     */
    public static String notBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (NetChar.isNullOrWhiteSpace(value)) {
            throw new IllegalArgumentException(name + " must not be empty or whitespace.");
        }
        return value;
    }
}
