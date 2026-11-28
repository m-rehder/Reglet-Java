package com.maganati.reglet.examples;

import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.WriteOptions;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * One example of the gallery: a category, a name, one sentence of what it shows, and either a document that is written
 * to the given formats or a custom action that writes its own files.
 *
 * @param document the document the example builds; written to every format in {@code formats}
 * @param formats the formats the document is written to (file extensions)
 * @param optionsFor writer options per file extension (a template, a PDF page template, encryption ...); may be null
 * @param action a custom action instead of {@code document} (reading, converting, merging PDFs, mail merge)
 */
public record Example(String category, String name, String description, Supplier<PortableDocument> document,
    List<String> formats, Function<String, WriteOptions<?>> optionsFor, Action action) {

    /** A custom action: it gets the output directory and returns the files it wrote. */
    @FunctionalInterface
    public interface Action {
        /** Writes the example's files into {@code output}. */
        List<Path> run(Path output) throws IOException;
    }

    /** An example that writes a document as DOCX, ODT and PDF. */
    static Example of(String category, String name, String description, Supplier<PortableDocument> document) {
        return new Example(category, name, description, document, List.of("docx", "odt", "pdf"), null, null);
    }

    /** An example with its own action. */
    static Example run(String category, String name, String description, Action action) {
        return new Example(category, name, description, null, List.of(), null, action);
    }

    /** The same example written to other formats. */
    Example withFormats(String... extensions) {
        return new Example(category, name, description, document, List.of(extensions), optionsFor, action);
    }

    /** The same example with writer options per file extension. */
    Example withOptions(Function<String, WriteOptions<?>> options) {
        return new Example(category, name, description, document, formats, options, action);
    }

    /** The file name prefix of the output, e.g. {@code basics-hello-world}. */
    public String fileName() {
        return category + "-" + name;
    }
}
