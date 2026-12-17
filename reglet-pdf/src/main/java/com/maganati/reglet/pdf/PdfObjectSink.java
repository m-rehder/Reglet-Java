package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import java.util.function.Consumer;

/** Where PDF objects are written: a new file ({@link PdfFileWriter}) or an incremental update. */
interface PdfObjectSink {
    /** Writes an object with the given number. */
    void writeObject(int objectNumber, Consumer<PdfTokenWriter> body);

    /** Writes a stream object with its data and further dictionary entries (null for none). */
    void writeStreamObject(int objectNumber, byte[] data, String extraDictionary);

    /** Writes a stream object with its data. */
    default void writeStreamObject(int objectNumber, byte[] data) {
        writeStreamObject(objectNumber, data, null);
    }
}
