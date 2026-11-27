package io.github.mrehder.reglet;

import java.util.Objects;

/** Configurable limits for resource consumption and document size. Protect server processes from oversized input. */
public final class ResourceLimits implements Cloneable {
    private long maxImageBytes = 32L * 1024 * 1024;
    private long maxImagePixels = 100_000_000L;
    private int maxBlocks = 1_000_000;
    private int maxTableCells = 1_000_000;
    private int maxTextLength = 10_000_000;
    private int maxNestingDepth = 256;
    private int maxPages = 100_000;
    private long maxTemplateCharacters = 256L * 1024 * 1024;

    /** Creates an instance with default values. */
    public ResourceLimits() {}

    /** The default limits. */
    public static final ResourceLimits DEFAULT = new ResourceLimits();

    /** Maximum byte count of an image (default: 32 MiB). */
    public long maxImageBytes() {
        return maxImageBytes;
    }

    /** Returns a copy with {@link #maxImageBytes()} set. */
    public ResourceLimits withMaxImageBytes(long value) {
        ResourceLimits copy = copy();
        copy.maxImageBytes = value;
        return copy;
    }

    /** Maximum pixel count of an image (default: 100 megapixels). */
    public long maxImagePixels() {
        return maxImagePixels;
    }

    /** Returns a copy with {@link #maxImagePixels()} set. */
    public ResourceLimits withMaxImagePixels(long value) {
        ResourceLimits copy = copy();
        copy.maxImagePixels = value;
        return copy;
    }

    /** Maximum number of blocks in the document (default: 1,000,000). */
    public int maxBlocks() {
        return maxBlocks;
    }

    /** Returns a copy with {@link #maxBlocks()} set. */
    public ResourceLimits withMaxBlocks(int value) {
        ResourceLimits copy = copy();
        copy.maxBlocks = value;
        return copy;
    }

    /** Maximum number of table cells in the document (default: 1,000,000). */
    public int maxTableCells() {
        return maxTableCells;
    }

    /** Returns a copy with {@link #maxTableCells()} set. */
    public ResourceLimits withMaxTableCells(int value) {
        ResourceLimits copy = copy();
        copy.maxTableCells = value;
        return copy;
    }

    /** Maximum text length of a text run (default: 10,000,000 characters). */
    public int maxTextLength() {
        return maxTextLength;
    }

    /** Returns a copy with {@link #maxTextLength()} set. */
    public ResourceLimits withMaxTextLength(int value) {
        ResourceLimits copy = copy();
        copy.maxTextLength = value;
        return copy;
    }

    /** Maximum nesting depth of tables, lists and notes (default: 256). The writers recurse per level, and a stack overflow would end the process instead of throwing. */
    public int maxNestingDepth() {
        return maxNestingDepth;
    }

    /** Returns a copy with {@link #maxNestingDepth()} set. */
    public ResourceLimits withMaxNestingDepth(int value) {
        ResourceLimits copy = copy();
        copy.maxNestingDepth = value;
        return copy;
    }

    /** Maximum number of pages a PDF may get (default: 100,000). */
    public int maxPages() {
        return maxPages;
    }

    /** Returns a copy with {@link #maxPages()} set. */
    public ResourceLimits withMaxPages(int value) {
        ResourceLimits copy = copy();
        copy.maxPages = value;
        return copy;
    }

    /** Maximum number of characters that binding a template may add in total (default: 256 MiB, the size up to which the readers accept a decompressed part). */
    public long maxTemplateCharacters() {
        return maxTemplateCharacters;
    }

    /** Returns a copy with {@link #maxTemplateCharacters()} set. */
    public ResourceLimits withMaxTemplateCharacters(long value) {
        ResourceLimits copy = copy();
        copy.maxTemplateCharacters = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof ResourceLimits other && Objects.equals(maxImageBytes, other.maxImageBytes) && Objects.equals(maxImagePixels, other.maxImagePixels) && Objects.equals(maxBlocks, other.maxBlocks) && Objects.equals(maxTableCells, other.maxTableCells) && Objects.equals(maxTextLength, other.maxTextLength) && Objects.equals(maxNestingDepth, other.maxNestingDepth) && Objects.equals(maxPages, other.maxPages) && Objects.equals(maxTemplateCharacters, other.maxTemplateCharacters);
    }

    @Override
    public int hashCode() {
        return Objects.hash(maxImageBytes, maxImagePixels, maxBlocks, maxTableCells, maxTextLength, maxNestingDepth, maxPages, maxTemplateCharacters);
    }

    private ResourceLimits copy() {
        try {
            return (ResourceLimits) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
