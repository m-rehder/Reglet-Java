package com.maganati.reglet;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Base class for format-specific writer options. Concrete options remain optional; if none is passed,
 * the respective writer's defaults apply. The withers return the concrete options type.
 *
 * @param <T> the concrete options type
 */
public abstract class WriteOptions<T extends WriteOptions<T>> implements Cloneable {
    private UnsupportedContentBehavior unsupportedContent = UnsupportedContentBehavior.WARN;
    private InvalidXmlCharacterBehavior invalidXmlCharacters = InvalidXmlCharacterBehavior.REPLACE;
    private ResourceLimits limits = ResourceLimits.DEFAULT;
    private boolean collectMetrics;
    private boolean streamNonSeekableOutput;
    private Consumer<WriteProgress> progress;

    /** Creates options with default values. */
    protected WriteOptions() {}

    /** Behavior for unsupported features. Default is {@link UnsupportedContentBehavior#WARN}. */
    public UnsupportedContentBehavior unsupportedContent() {
        return unsupportedContent;
    }

    /** Returns a copy with {@link #unsupportedContent()} set. */
    public T withUnsupportedContent(UnsupportedContentBehavior value) {
        T copy = copy();
        WriteOptions<T> target = copy;
        target.unsupportedContent = Objects.requireNonNull(value, "unsupportedContent");
        return copy;
    }

    /** Behavior for characters that XML 1.0 does not allow (DOCX/ODT). Default is {@link InvalidXmlCharacterBehavior#REPLACE}. */
    public InvalidXmlCharacterBehavior invalidXmlCharacters() {
        return invalidXmlCharacters;
    }

    /** Returns a copy with {@link #invalidXmlCharacters()} set. */
    public T withInvalidXmlCharacters(InvalidXmlCharacterBehavior value) {
        T copy = copy();
        WriteOptions<T> target = copy;
        target.invalidXmlCharacters = Objects.requireNonNull(value, "invalidXmlCharacters");
        return copy;
    }

    /** Configurable resource and document limits. */
    public ResourceLimits limits() {
        return limits;
    }

    /** Returns a copy with {@link #limits()} set. */
    public T withLimits(ResourceLimits value) {
        T copy = copy();
        WriteOptions<T> target = copy;
        target.limits = Objects.requireNonNull(value, "limits");
        return copy;
    }

    /** Whether {@link WriteResult#metrics()} (duration, pages, bytes) is collected. Default is {@code false}. */
    public boolean collectMetrics() {
        return collectMetrics;
    }

    /** Returns a copy with {@link #collectMetrics()} set. */
    public T withCollectMetrics(boolean value) {
        T copy = copy();
        WriteOptions<T> target = copy;
        target.collectMetrics = value;
        return copy;
    }

    /**
     * Whether a non-seekable target is written directly instead of building the output completely in
     * memory. Benefit: no complete intermediate buffer (important for large documents). If the build
     * aborts, already-written data can remain in the target. Default is {@code false}.
     */
    public boolean streamNonSeekableOutput() {
        return streamNonSeekableOutput;
    }

    /** Returns a copy with {@link #streamNonSeekableOutput()} set. */
    public T withStreamNonSeekableOutput(boolean value) {
        T copy = copy();
        WriteOptions<T> target = copy;
        target.streamNonSeekableOutput = value;
        return copy;
    }

    /**
     * Optional progress receiver (phase AE, AE01); the writers report the completed sections ("section"). The PDF writer
     * also reports every page as it starts ("page", with the page count of the previous layout pass as total, 0 while
     * unknown; a document with a table of contents or page count is laid out twice and counts again), and paged HTML
     * every page it paints ("html page").
     */
    public Consumer<WriteProgress> progress() {
        return progress;
    }

    /** Returns a copy with {@link #progress()} set ({@code null} for none). */
    public T withProgress(Consumer<WriteProgress> value) {
        T copy = copy();
        WriteOptions<T> target = copy;
        target.progress = value;
        return copy;
    }

    /** A shallow copy for the withers of this class and its subclasses. */
    @SuppressWarnings("unchecked")
    protected final T copy() {
        try {
            return (T) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
