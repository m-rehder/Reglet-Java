package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.WriteMetrics;
import io.github.mrehder.reglet.WriteOptions;
import io.github.mrehder.reglet.WriteResult;
import io.github.mrehder.reglet.WriteWarning;
import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.time.Duration;
import java.util.List;

/**
 * Shared output logic of the writers. A file stream (the Java counterpart of a seekable .NET stream)
 * and, with {@link WriteOptions#streamNonSeekableOutput()}, any stream are written directly; any other
 * stream gets the output only after it was built completely in memory, so an error or cancellation
 * during the build leaves no half output. Internal API.
 */
public final class WriterOutput {
    /** Builds the document into the stream and returns the page count, or null when the format has none. */
    @FunctionalInterface
    public interface Build {
        Integer build(OutputStream output) throws IOException;
    }

    private WriterOutput() {}

    public static WriteResult write(OutputStream output, Build build, List<WriteWarning> warnings, WriteOptions<?> options)
        throws IOException {
        long start = options.collectMetrics() ? System.nanoTime() : 0;
        if (output instanceof FileOutputStream || options.streamNonSeekableOutput()) {
            // Write directly: no complete intermediate buffer; the offsets are tracked via the counted bytes.
            CountingOutputStream counting = new CountingOutputStream(output);
            Integer pages = build.build(counting);
            counting.flush();
            return result(warnings, options, start, pages, counting.written());
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Integer pages = build.build(buffer);
        buffer.writeTo(output);
        output.flush();
        return result(warnings, options, start, pages, buffer.size());
    }

    private static WriteResult result(List<WriteWarning> warnings, WriteOptions<?> options, long start, Integer pages, long bytes) {
        WriteResult result = new WriteResult(warnings);
        if (!options.collectMetrics()) {
            return result;
        }
        return result.withMetrics(new WriteMetrics().withDuration(Duration.ofNanos(System.nanoTime() - start)).withPages(pages).withBytes(bytes));
    }
}
