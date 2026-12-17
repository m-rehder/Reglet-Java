package com.maganati.reglet.internal;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.RegletError;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XmlException;
import com.maganati.reglet.internal.xml.XmlParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.BufferUnderflowException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.zip.DataFormatException;
import java.util.zip.ZipException;

/**
 * Fixed limits and error mapping for the readers. Read files are foreign inputs: compression bombs and
 * malformed structures must neither use unbounded memory nor end with an arbitrary runtime exception.
 * Internal API.
 */
public final class ReaderGuard {
    /** Maximum byte count of a decompressed ZIP entry or PDF stream (256 MiB). */
    public static final int MAX_DECODED_BYTES = 256 * 1024 * 1024;
    /** Maximum byte count of a seekable source file before it is parsed (512 MiB). */
    public static final int MAX_INPUT_BYTES = 512 * 1024 * 1024;
    /** Maximum byte count of a non-seekable source (256 MiB; the read keeps a second buffer). */
    public static final int MAX_NON_SEEKABLE_INPUT_BYTES = 256 * 1024 * 1024;
    /** Maximum element depth of a foreign XML part; real documents stay far below it. */
    public static final int MAX_XML_DEPTH = 1024;
    /** Bytes the media parts of one document may decompress to in total. */
    public static final long MAX_MEDIA_BYTES_PER_DOCUMENT = MAX_DECODED_BYTES;
    /** The data points all charts of one read may hold. */
    public static final int MAX_CHART_POINTS_PER_DOCUMENT = 1_000_000;

    /** Pixels the BMP, GIF and TIFF pictures of one document may decode to in total: ten pictures at the limit of one. */
    public static final long MAX_CONVERTED_PIXELS_PER_DOCUMENT = 1_000_000_000;

    /** A read that may fail with an I/O error. */
    @FunctionalInterface
    public interface Read<T> {
        T read() throws IOException;
    }

    private ReaderGuard() {}

    /** Maximum number of characters read in a text run. */
    public static int maxTextLength() {
        return ResourceLimits.DEFAULT.maxTextLength();
    }

    /**
     * Whether a hyperlink target from a read file may be adopted: http, https, mailto, a bookmark or a
     * relative path. Other schemes (javascript:, file:, smb:, …) and network paths are not.
     */
    public static boolean isAllowedLinkTarget(String target) {
        String compact = compact(target);
        if (compact.length() >= 2 && isSlash(compact.charAt(0)) && isSlash(compact.charAt(1))) {
            return false;
        }
        int end = schemeEnd(compact);
        if (end < 0 || compact.charAt(end) != ':') {
            return true;
        }
        String scheme = compact.substring(0, end).toLowerCase(Locale.ROOT);
        return scheme.equals("http") || scheme.equals("https") || scheme.equals("mailto");
    }

    /**
     * Whether a link target runs code or carries a document when it is followed ({@code javascript:},
     * {@code vbscript:}, {@code data:}); spaces and control characters are ignored as a browser does.
     */
    public static boolean isScriptLinkTarget(String target) {
        String compact = compact(target);
        int end = schemeEnd(compact);
        if (end <= 0 || compact.charAt(end) != ':') {
            return false;
        }
        String scheme = compact.substring(0, end).toLowerCase(Locale.ROOT);
        return scheme.equals("javascript") || scheme.equals("vbscript") || scheme.equals("data");
    }

    private static String compact(String target) {
        Objects.requireNonNull(target, "target");
        StringBuilder compact = new StringBuilder(target.length());
        for (int i = 0; i < target.length(); i++) {
            if (target.charAt(i) > ' ') {
                compact.append(target.charAt(i));
            }
        }
        return compact.toString();
    }

    private static boolean isSlash(char c) {
        return c == '/' || c == '\\';
    }

    private static int schemeEnd(String compact) {
        for (int i = 0; i < compact.length(); i++) {
            if (":/?#\\".indexOf(compact.charAt(i)) >= 0) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Loads a foreign XML part without DTD processing and within the depth limit, keeping whitespace as
     * .NET's {@code XDocument.Load(XmlReader)} does. Every reader loads foreign XML through these methods.
     */
    public static XDocument loadXml(InputStream stream) {
        return XmlParser.parse(stream, true, true);
    }

    /** Loads foreign XML bytes; see {@link #loadXml(InputStream)}. */
    public static XDocument loadXml(byte[] data) {
        return XmlParser.parse(data, true, true);
    }

    /** Parses a foreign XML text; see {@link #loadXml(InputStream)}. */
    public static XDocument parseXml(String xml) {
        return XmlParser.parse(xml, true, true);
    }

    /** Opens a ZIP entry such that at most {@link #MAX_DECODED_BYTES} are read. */
    public static InputStream openBounded(ZipReader.Entry entry) throws IOException {
        return new BoundedInputStream(entry.open(), MAX_DECODED_BYTES, entry.fullName());
    }

    /**
     * Opens a file to read as a {@link FileInputStream}, so that it counts as seekable ({@code Files.newInputStream}
     * returns a channel stream, which would get the lower limit for non-seekable input).
     */
    public static InputStream open(Path path) throws IOException {
        return path.getFileSystem() == FileSystems.getDefault() ? new FileInputStream(path.toFile()) : Files.newInputStream(path);
    }

    /**
     * Reads a source stream completely, bounded by the matching input limit (a file or byte array counts
     * as seekable, like a .NET {@code FileStream} or {@code MemoryStream}).
     */
    public static byte[] readAllBounded(InputStream input, String what) throws IOException {
        boolean seekable = input instanceof FileInputStream || input instanceof ByteArrayInputStream;
        return readAllBounded(input, what, seekable ? MAX_INPUT_BYTES : MAX_NON_SEEKABLE_INPUT_BYTES);
    }

    /** Reads a source stream completely, bounded by {@code maxBytes}. */
    public static byte[] readAllBounded(InputStream input, String what, int maxBytes) throws IOException {
        Objects.requireNonNull(input, "input");
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive.");
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[81920];
        int read;
        while ((read = input.read(chunk, 0, chunk.length)) > 0) {
            if ((long) buffer.size() + read > maxBytes) {
                throw new DocumentValidationException(what + ": the file exceeds the limit of " + maxBytes + " bytes.");
            }
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    /** Reads a package entry completely, bounded while inflating, so a compression bomb never occupies more than the limit. */
    public static byte[] readBoundedBytes(ZipReader.Entry entry, long limit) throws IOException {
        try (InputStream stream = new BoundedInputStream(entry.open(), Math.min(limit, MAX_DECODED_BYTES), entry.fullName())) {
            return stream.readAllBytes();
        }
    }

    /** The media budget of one read; see {@link #MAX_MEDIA_BYTES_PER_DOCUMENT}. */
    public static final class MediaBudget {
        private long used;
        private long pixels;

        /** Reads a media part after charging its declared size: once the budget is spent, nothing more is decompressed. */
        public byte[] read(ZipReader.Entry entry, long limit) throws IOException {
            used += entry.length();
            if (used > MAX_MEDIA_BYTES_PER_DOCUMENT) {
                throw new DocumentValidationException("The media parts of the document exceed the limit of " + MAX_MEDIA_BYTES_PER_DOCUMENT + " bytes.");
            }
            return readBoundedBytes(entry, limit);
        }

        /**
         * Charges the pixels a BMP, GIF or TIFF picture (also one inside a metafile) decodes to: a header of a few bytes
         * can claim the largest image, so a document of many would cost each one's time and memory.
         *
         * @throws ImageException the pictures of the document exceed {@link #MAX_CONVERTED_PIXELS_PER_DOCUMENT}
         */
        public void chargePixels(long count) {
            pixels += count;
            if (pixels > MAX_CONVERTED_PIXELS_PER_DOCUMENT) {
                throw new ImageException("The converted images of the document exceed the limit of " + MAX_CONVERTED_PIXELS_PER_DOCUMENT + " pixels.");
            }
        }
    }

    /** The chart budget of one read: points cost no bytes, so they are counted. */
    public static final class ChartBudget {
        private long used;

        public void take(long points) {
            used += points;
            if (used > MAX_CHART_POINTS_PER_DOCUMENT) {
                throw new DocumentValidationException("The charts of the document exceed the limit of " + MAX_CHART_POINTS_PER_DOCUMENT + " data points.");
            }
        }
    }

    /**
     * Reads every entry of a package whose signatures are checked, bounded by the input limit and in total
     * by {@link #MAX_DECODED_BYTES}. Two entries with the same name fail like a damaged package.
     */
    public static Map<String, byte[]> readPackageParts(byte[] packageBytes, String what) throws IOException {
        if (packageBytes.length > MAX_INPUT_BYTES) {
            throw new DocumentValidationException(what + ": the file exceeds the input size limit.");
        }
        ZipReader zip = new ZipReader(packageBytes);
        long total = 0;
        for (ZipReader.Entry entry : zip.entries()) {
            total += entry.length();
        }
        if (total > MAX_DECODED_BYTES) {
            throw new DocumentValidationException(what + ": the package exceeds the decoded size limit.");
        }
        Map<String, byte[]> parts = new LinkedHashMap<>();
        long remaining = MAX_DECODED_BYTES;
        for (ZipReader.Entry entry : zip.entries()) {
            byte[] data = readBoundedBytes(entry, remaining);
            remaining -= data.length;
            if (parts.putIfAbsent(entry.fullName(), data) != null) {
                throw new IllegalArgumentException("An item with the same key has already been added: " + entry.fullName());
            }
        }
        return parts;
    }

    /**
     * Guards recursive descent over foreign structures. Java has no stack probe like .NET's
     * {@code EnsureSufficientExecutionStack}; {@link #run} maps a {@link StackOverflowError} instead.
     */
    public static void ensureStack() {
        // shortcut: no-op; deep input fails with StackOverflowError, which run() turns into a validation error.
    }

    public static void checkDecodedLength(long length, String what) {
        if (length > MAX_DECODED_BYTES) {
            throw new DocumentValidationException(what + " exceeds the limit of " + MAX_DECODED_BYTES + " bytes when decompressed.");
        }
    }

    /**
     * Performs a read operation and maps exceptions that can only arise from malformed input to
     * {@link DocumentValidationException}. Its own errors and cancellation remain unchanged.
     */
    public static <T> T run(String format, Read<T> read) throws IOException {
        try {
            return read.read();
        } catch (StackOverflowError error) {
            throw new DocumentValidationException(format + ": the file is corrupted or invalid.", error);
        } catch (IOException | RuntimeException exception) {
            if (isMalformedInput(exception)) {
                throw new DocumentValidationException(format + ": the file is corrupted or invalid.", exception);
            }
            throw exception;
        }
    }

    private static boolean isMalformedInput(Exception exception) {
        if (exception instanceof RegletError) {
            return false;
        }
        Throwable cause = exception instanceof UncheckedIOException unchecked ? unchecked.getCause() : exception;
        return cause instanceof IndexOutOfBoundsException || cause instanceof ClassCastException
            || cause instanceof IllegalArgumentException || cause instanceof ArithmeticException
            || cause instanceof NoSuchElementException || cause instanceof XmlException || cause instanceof ZipException
            || cause instanceof EOFException || cause instanceof NegativeArraySizeException
            || cause instanceof BufferUnderflowException || cause.getCause() instanceof DataFormatException
            || cause.getCause() instanceof GeneralSecurityException;
    }

    private static final class BoundedInputStream extends FilterInputStream {
        private final long limit;
        private final String name;
        private long read;

        BoundedInputStream(InputStream inner, long limit, String name) {
            super(inner);
            this.limit = limit;
            this.name = name;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                count(1);
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = super.read(buffer, offset, length);
            if (count > 0) {
                count(count);
            }
            return count;
        }

        private void count(int bytes) {
            read += bytes;
            if (read > limit) {
                throw new DocumentValidationException("The package entry '" + name + "' exceeds the limit of " + limit + " bytes when decompressed.");
            }
        }
    }
}
