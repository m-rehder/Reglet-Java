package com.maganati.reglet.pdf;

import com.maganati.reglet.Block;
import com.maganati.reglet.TextRun;
import java.util.ArrayList;
import java.util.List;

/** A text line read from a page: baseline, size, runs and the segments it was built from; or a recovered block. */
final class PdfReaderLine {
    final double y;
    final double size;
    final List<TextRun> runs;
    PdfTextSegment last;
    final List<PdfTextSegment> segments = new ArrayList<>();
    Block image;

    PdfReaderLine(double y, double size, List<TextRun> runs) {
        this.y = y;
        this.size = size;
        this.runs = runs;
    }
}
