package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.internal.CountingOutputStream;
import com.maganati.reglet.internal.NetFormat;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Writes PDF tokens (names, numbers, strings, arrays, dictionaries) ASCII-encoded and correctly escaped. I/O errors of
 * the target surface as {@link UncheckedIOException}; the writer entry unwraps them.
 */
public final class PdfTokenWriter {
    private final CountingOutputStream stream;

    /** The active security handler (phase AD); strings are encrypted with the current object number unless suppressed. */
    public PdfEncryptor security;
    /** Object number used for the per-object key. */
    public int objectNumber;
    /** Suppresses encryption for the current scope (default: no encryption). */
    public boolean suppressEncryption = true;

    public PdfTokenWriter(OutputStream stream) {
        Objects.requireNonNull(stream, "stream");
        this.stream = stream instanceof CountingOutputStream counting ? counting : new CountingOutputStream(stream);
    }

    public long position() {
        return stream.written();
    }

    /** The counted target (raw bytes go through it so positions stay right). */
    public OutputStream stream() {
        return stream;
    }

    public void writeByte(int value) {
        try {
            stream.write(value);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void writeBytes(byte[] bytes) {
        writeBytes(bytes, 0, bytes.length);
    }

    public void writeBytes(byte[] bytes, int offset, int length) {
        try {
            stream.write(bytes, offset, length);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Writes raw ASCII characters (structural tokens). */
    public void writeRaw(String ascii) {
        Objects.requireNonNull(ascii, "ascii");
        byte[] bytes = new byte[ascii.length()];
        for (int index = 0; index < bytes.length; index++) {
            bytes[index] = (byte) ascii.charAt(index);
        }
        writeBytes(bytes);
    }

    public void writeInteger(long value) {
        writeRaw(value + " ");
    }

    /** {@code value.ToString("0.#####")}, with "-0" written as "0". */
    public static String number(double value) {
        String text = NetFormat.fixed(value, 5);
        return text.equals("-0") || text.isEmpty() ? "0" : text;
    }

    public void writeNumber(double value) {
        writeRaw(number(value) + " ");
    }

    /** Writes a number from a foreign file without rounding it. */
    public void writeExactNumber(double value) {
        String text;
        if (!Double.isFinite(value)) {
            text = "0";
        } else if (Math.abs(value) >= 1e28) {
            text = NetFormat.fixedPoint(value, 0);
        } else {
            // PDF has no exponent notation; (decimal)value keeps 15 significant digits.
            text = NetFormat.roundTrip(value);
            if (text.contains("E")) {
                BigDecimal decimal = new BigDecimal(value).round(new MathContext(15)).stripTrailingZeros();
                text = decimal.signum() == 0 ? "0" : decimal.toPlainString();
            }
        }
        writeRaw(text + " ");
    }

    public void writeBoolean(boolean value) {
        writeRaw(value ? "true " : "false ");
    }

    /** Writes a PDF name (with {@code /} and {@code #XX} escaping). */
    public void writeName(String name) {
        Objects.requireNonNull(name, "name");
        writeNameBytes(name.getBytes(StandardCharsets.UTF_8));
    }

    /** Writes a name read from a file, whose characters are the original bytes. */
    public void writeParsedName(String name) {
        Objects.requireNonNull(name, "name");
        writeNameBytes(name.getBytes(StandardCharsets.ISO_8859_1));
    }

    private void writeNameBytes(byte[] bytes) {
        writeByte('/');
        for (byte value : bytes) {
            int unsigned = value & 0xFF;
            if (isRegularNameCharacter(unsigned)) {
                writeByte(unsigned);
            } else {
                writeRaw(String.format("#%02X", unsigned));
            }
        }
        writeByte(' ');
    }

    /** Writes a literal string from Latin1 bytes with escape sequences. */
    public void writeLiteralString(byte[] bytes) {
        byte[] encrypted = tryEncrypt(bytes);
        if (encrypted != null) {
            writeHexStringRaw(encrypted);
            return;
        }

        writeByte('(');
        for (byte value : bytes) {
            int unsigned = value & 0xFF;
            if (unsigned == '(' || unsigned == ')' || unsigned == '\\') {
                writeByte('\\');
                writeByte(unsigned);
            } else if (unsigned < 32 || unsigned > 126) {
                writeByte('\\');
                writeRaw(String.format("%3s", Integer.toOctalString(unsigned)).replace(' ', '0'));
            } else {
                writeByte(unsigned);
            }
        }
        writeByte(')');
        writeByte(' ');
    }

    /** Writes ASCII directly and other texts losslessly as a UTF-16BE PDF string. */
    public void writeLiteralString(String value) {
        Objects.requireNonNull(value, "value");
        if (value.chars().allMatch(c -> c >= ' ' && c <= '~')) {
            writeLiteralString(value.getBytes(StandardCharsets.US_ASCII));
            return;
        }
        writeHexString(PdfTextString.toUtf16Be(value));
    }

    /** Writes a hex string from bytes. */
    public void writeHexString(byte[] bytes) {
        byte[] encrypted = tryEncrypt(bytes);
        writeHexStringRaw(encrypted != null ? encrypted : bytes);
    }

    private void writeHexStringRaw(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2 + 3).append('<');
        for (byte value : bytes) {
            text.append(String.format("%02X", value & 0xFF));
        }
        writeRaw(text.append("> ").toString());
    }

    /** Writes an indirect reference {@code N 0 R}. */
    public void writeReference(int number) {
        writeRaw(number + " 0 R ");
    }

    public void writeNull() {
        writeRaw("null ");
    }

    /** Writes an array {@code [ … ]}. */
    public void writeArray(Consumer<PdfTokenWriter> body) {
        Objects.requireNonNull(body, "body");
        writeByte('[');
        body.accept(this);
        writeByte(']');
    }

    /** Writes a dictionary {@code << … >>}. */
    public void writeDictionary(Consumer<PdfTokenWriter> body) {
        Objects.requireNonNull(body, "body");
        writeRaw("<<");
        body.accept(this);
        writeRaw(">>");
    }

    private static boolean isRegularNameCharacter(int value) {
        return value > 32 && value < 127 && "()<>[]{}/%#".indexOf(value) < 0;
    }

    private byte[] tryEncrypt(byte[] bytes) {
        return security != null && !suppressEncryption ? security.encrypt(bytes.clone(), objectNumber) : null;
    }
}
