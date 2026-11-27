package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.NetChar;
import java.util.Objects;
import java.util.Optional;

/**
 * An RGB color value without a dependency on backend types. The channels are limited to 0–255; hex
 * values are validated.
 *
 * @param red red channel (0–255)
 * @param green green channel (0–255)
 * @param blue blue channel (0–255)
 */
public record Color(int red, int green, int blue) {
    /** Black (0, 0, 0). */
    public static final Color BLACK = new Color(0, 0, 0);
    /** White (255, 255, 255). */
    public static final Color WHITE = new Color(255, 255, 255);

    /**
     * Creates a color from the three color channels.
     *
     * @throws IllegalArgumentException a channel is outside 0–255 (C# uses {@code byte})
     */
    public Color {
        if ((red | green | blue) >>> 8 != 0) {
            throw new IllegalArgumentException("Color channels must be between 0 and 255.");
        }
    }

    /** Creates a color from the three color channels. */
    public static Color fromRgb(int red, int green, int blue) {
        return new Color(red, green, blue);
    }

    /**
     * Creates a color from a hex value of the form {@code RRGGBB} or {@code #RRGGBB}.
     *
     * @throws IllegalArgumentException the value is not a valid six-digit hex value
     */
    public static Color fromHex(String value) {
        Objects.requireNonNull(value, "value");
        return tryParseHex(value).orElseThrow(() ->
            new IllegalArgumentException("Invalid color value '" + value + "'. Expected e.g. '#1A2B3C'."));
    }

    /** Parses a hex value of the form {@code RRGGBB} or {@code #RRGGBB} without throwing. */
    public static Optional<Color> tryParseHex(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String hex = value.startsWith("#") ? value.substring(1) : value;
        if (hex.length() != 6 || !hex.chars().allMatch(c -> NetChar.isAsciiHexDigit((char) c))) {
            return Optional.empty();
        }
        int rgb = Integer.parseInt(hex, 16);
        return Optional.of(new Color(rgb >> 16, (rgb >> 8) & 0xFF, rgb & 0xFF));
    }

    @Override
    public String toString() {
        return String.format("#%02X%02X%02X", red, green, blue);
    }
}
