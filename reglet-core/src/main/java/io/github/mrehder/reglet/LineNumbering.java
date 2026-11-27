package io.github.mrehder.reglet;

import java.util.Objects;

/** The line numbering of a section: the numbers are placed in the margin next to the text lines (phase D). DOCX writes {@code w:lnNumType}, ODT the document-wide {@code text:linenumbering-configuration}, the PDF draws the numbers in the left margin. */
public final class LineNumbering implements Cloneable {
    private int countBy = 1;
    private int start = 1;
    private Length distance = Length.fromPoints(12);
    private LineNumberRestart restart = LineNumberRestart.NEW_PAGE;

    /** Creates an instance with default values. */
    public LineNumbering() {}

    /** Every n-th line receives a number; 1 numbers every line. */
    public int countBy() {
        return countBy;
    }

    /** Returns a copy with {@link #countBy()} set. */
    public LineNumbering withCountBy(int value) {
        if (value < 1) {
            throw new IllegalArgumentException("countBy must be at least 1.");
        }
        LineNumbering copy = copy();
        copy.countBy = value;
        return copy;
    }

    /** The number of the first line. */
    public int start() {
        return start;
    }

    /** Returns a copy with {@link #start()} set. */
    public LineNumbering withStart(int value) {
        if (value < 0) {
            throw new IllegalArgumentException("start must not be negative.");
        }
        LineNumbering copy = copy();
        copy.start = value;
        return copy;
    }

    /** The distance between the text and the numbers (default 12 pt). */
    public Length distance() {
        return distance;
    }

    /** Returns a copy with {@link #distance()} set. */
    public LineNumbering withDistance(Length value) {
        Objects.requireNonNull(value, "distance");
        if (value.points() < 0) {
            throw new IllegalArgumentException("distance must not be negative.");
        }
        LineNumbering copy = copy();
        copy.distance = value;
        return copy;
    }

    /** When the numbering restarts (default: on every page). */
    public LineNumberRestart restart() {
        return restart;
    }

    /** Returns a copy with {@link #restart()} set. */
    public LineNumbering withRestart(LineNumberRestart value) {
        Objects.requireNonNull(value, "restart");
        LineNumbering copy = copy();
        copy.restart = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof LineNumbering other && Objects.equals(countBy, other.countBy) && Objects.equals(start, other.start) && Objects.equals(distance, other.distance) && Objects.equals(restart, other.restart);
    }

    @Override
    public int hashCode() {
        return Objects.hash(countBy, start, distance, restart);
    }

    private LineNumbering copy() {
        try {
            return (LineNumbering) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
