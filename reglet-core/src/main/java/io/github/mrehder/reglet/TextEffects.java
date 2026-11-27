package io.github.mrehder.reglet;

/**
 * Visual effects of the glyphs; a set of flags (C# {@code [Flags] enum}). Combine with {@link #or}.
 *
 * @param bits the flag bits ({@link #OUTLINE} = 1, {@link #SHADOW} = 2, {@link #EMBOSS} = 4, {@link #ENGRAVE} = 8)
 */
public record TextEffects(int bits) {
    /** No effect; switches inherited effects off. */
    public static final TextEffects NONE = new TextEffects(0);
    /** Only the outline of the glyphs is drawn. */
    public static final TextEffects OUTLINE = new TextEffects(1);
    /** A shadow behind the text. */
    public static final TextEffects SHADOW = new TextEffects(2);
    /** Raised letters (relief). */
    public static final TextEffects EMBOSS = new TextEffects(4);
    /** Pressed-in letters (engraved). */
    public static final TextEffects ENGRAVE = new TextEffects(8);

    /** The combination of both effect sets. */
    public TextEffects or(TextEffects other) {
        return new TextEffects(bits | other.bits);
    }

    /** Whether all flags of {@code flag} are set (C# {@code HasFlag}). */
    public boolean has(TextEffects flag) {
        return (bits & flag.bits) == flag.bits;
    }
}
