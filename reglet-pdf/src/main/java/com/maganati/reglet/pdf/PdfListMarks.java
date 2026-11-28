package com.maganati.reglet.pdf;

import com.maganati.reglet.Field;
import com.maganati.reglet.IndexEntry;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.internal.FigureIndexScan;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Anchors of the captions (table of figures) and index marks, so their list entries can link to them. */
final class PdfListMarks {
    /** A caption: its anchor id, label and text. */
    record CaptionMark(int id, String label, String text) {}

    /** An index mark: its anchor id and entry. */
    record IndexMark(int id, IndexEntry entry) {}

    private final Map<Field, Integer> captionIds = new IdentityHashMap<>();
    private final Map<IndexEntry, Integer> markIds = new IdentityHashMap<>();
    private final List<CaptionMark> captions = new ArrayList<>();
    private final List<IndexMark> marks = new ArrayList<>();

    private PdfListMarks() {}

    List<CaptionMark> captions() {
        return captions;
    }

    List<IndexMark> marks() {
        return marks;
    }

    static PdfListMarks collect(PortableDocument document) {
        PdfListMarks result = new PdfListMarks();
        // Distinct labels, case-insensitive, in first-seen order.
        List<String> labels = new ArrayList<>();
        TreeSet<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Section section : document.sections()) {
            for (String label : FigureIndexScan.captionLabels(section.blocks())) {
                if (seen.add(label)) {
                    labels.add(label);
                }
            }
        }
        for (String label : labels) {
            for (FigureIndexScan.Caption caption : FigureIndexScan.captions(document, label)) {
                if (!result.captionIds.containsKey(caption.sequence())) {
                    result.captionIds.put(caption.sequence(), result.captions.size());
                    result.captions.add(new CaptionMark(result.captions.size(), caption.label(), caption.text()));
                }
            }
        }
        // The captions of different labels are collected label by label; the order of the ids only has to be stable.
        for (IndexEntry entry : FigureIndexScan.marks(document)) {
            if (!result.markIds.containsKey(entry)) {
                result.markIds.put(entry, result.marks.size());
                result.marks.add(new IndexMark(result.marks.size(), entry));
            }
        }
        return result;
    }

    String captionAnchor(Field field) {
        Integer id = captionIds.get(field);
        return id != null ? captionAnchor(id) : null;
    }

    String markAnchor(IndexEntry entry) {
        Integer id = markIds.get(entry);
        return id != null ? markAnchor(id) : null;
    }

    static String captionAnchor(int id) {
        return "_PdCap" + id;
    }

    static String markAnchor(int id) {
        return "_PdIdx" + id;
    }
}
