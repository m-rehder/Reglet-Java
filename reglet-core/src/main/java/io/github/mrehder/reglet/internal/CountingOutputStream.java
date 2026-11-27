package io.github.mrehder.reglet.internal;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Forwards writes to a target stream and counts the bytes, so the PDF and ZIP writers that only advance
 * their offsets can write straight to a stream (C# {@code CountingStream}). Closing does not close the
 * target. Internal API.
 */
public final class CountingOutputStream extends FilterOutputStream {
    private long written;

    public CountingOutputStream(OutputStream inner) {
        super(inner);
    }

    /** Number of bytes written so far. */
    public long written() {
        return written;
    }

    @Override
    public void write(int value) throws IOException {
        out.write(value);
        written++;
    }

    @Override
    public void write(byte[] buffer, int offset, int count) throws IOException {
        out.write(buffer, offset, count);
        written += count;
    }

    @Override
    public void close() throws IOException {
        flush();
    }
}
