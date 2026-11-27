package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;
import java.util.Objects;

/** A text-based watermark that is placed behind the page content (phase S). */
public final class Watermark implements Cloneable {
    private double opacity = 0.1;
    private double rotation = 45;
    private Length fontSize = Length.fromPoints(48);
    private Color color = Color.fromRgb(0x80, 0x80, 0x80);

    private final String text;

    /** Creates a watermark with the specified text. */
    public Watermark(String text) {
        this.text = Guard.notBlank(text, "text");
    }

    /** The displayed text. */
    public String text() {
        return text;
    }

    /** Opacity between 0 (invisible) and 1 (opaque). Default is 0.1. */
    public double opacity() {
        return opacity;
    }

    /** Returns a copy with {@link #opacity()} set. */
    public Watermark withOpacity(double value) {
        if (!Double.isFinite(value) || value < 0 || value > 1) {
            throw new IllegalArgumentException("Opacity must be between 0 and 1.");
        }
        Watermark copy = copy();
        copy.opacity = value;
        return copy;
    }

    /** Rotation in degrees (counterclockwise), e.g. 45 for a diagonal. Default is 45. */
    public double rotation() {
        return rotation;
    }

    /** Returns a copy with {@link #rotation()} set. */
    public Watermark withRotation(double value) {
        if (!Double.isFinite(value) || value < -360 || value > 360) {
            throw new IllegalArgumentException("Rotation must be between -360 and 360 degrees.");
        }
        Watermark copy = copy();
        copy.rotation = value;
        return copy;
    }

    /** Font size of the watermark. Default is 48 points. */
    public Length fontSize() {
        return fontSize;
    }

    /** Returns a copy with {@link #fontSize()} set. */
    public Watermark withFontSize(Length value) {
        Objects.requireNonNull(value, "fontSize");
        if (value.points() <= 0) {
            throw new IllegalArgumentException("Font size must be positive.");
        }
        Watermark copy = copy();
        copy.fontSize = value;
        return copy;
    }

    /** Watermark color. Default is a medium gray. */
    public Color color() {
        return color;
    }

    /** Returns a copy with {@link #color()} set. */
    public Watermark withColor(Color value) {
        Objects.requireNonNull(value, "color");
        Watermark copy = copy();
        copy.color = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Watermark other && Objects.equals(opacity, other.opacity) && Objects.equals(rotation, other.rotation) && Objects.equals(fontSize, other.fontSize) && Objects.equals(color, other.color);
    }

    @Override
    public int hashCode() {
        return Objects.hash(opacity, rotation, fontSize, color);
    }

    private Watermark copy() {
        try {
            return (Watermark) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
