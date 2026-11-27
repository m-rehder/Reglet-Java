package io.github.mrehder.reglet;

import java.time.Duration;
import java.util.Objects;

/** Optional metrics of a write operation. They are only filled if {@link WriteOptions#collectMetrics()} is enabled. */
public final class WriteMetrics implements Cloneable {
    private Duration duration = Duration.ZERO;
    private Integer pages;
    private long bytes;

    /** Creates an instance with default values. */
    public WriteMetrics() {}

    /** Duration of the write operation (build and transfer). */
    public Duration duration() {
        return duration;
    }

    /** Returns a copy with {@link #duration()} set. */
    public WriteMetrics withDuration(Duration value) {
        Objects.requireNonNull(value, "duration");
        WriteMetrics copy = copy();
        copy.duration = value;
        return copy;
    }

    /** Page count if the format knows it (PDF). DOCX and ODT flow freely and report {@code null}. */
    public Integer pages() {
        return pages;
    }

    /** Returns a copy with {@link #pages()} set. */
    public WriteMetrics withPages(Integer value) {
        WriteMetrics copy = copy();
        copy.pages = value;
        return copy;
    }

    /** Bytes written to the target. */
    public long bytes() {
        return bytes;
    }

    /** Returns a copy with {@link #bytes()} set. */
    public WriteMetrics withBytes(long value) {
        WriteMetrics copy = copy();
        copy.bytes = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof WriteMetrics other && Objects.equals(duration, other.duration) && Objects.equals(pages, other.pages) && Objects.equals(bytes, other.bytes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(duration, pages, bytes);
    }

    private WriteMetrics copy() {
        try {
            return (WriteMetrics) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
