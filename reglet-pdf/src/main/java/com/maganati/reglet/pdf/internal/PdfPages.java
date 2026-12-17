package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.ReaderGuard;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The pages of a PDF and their content, for the page operations, the reader and the rasterizer. */
public final class PdfPages {
    private static final List<String> INHERITABLE_KEYS = List.of("Resources", "MediaBox", "CropBox", "Rotate");

    private PdfPages() {}

    public record PageRef(int page, PdfDictionary inherited) {}

    public static List<PageRef> collectPages(PdfFile file) {
        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        if (catalog == null || !(catalog.get("Pages") instanceof PdfReference pagesReference)) {
            throw new DocumentValidationException("PDF catalog or page tree is missing.");
        }
        List<PageRef> pages = new ArrayList<>();
        walk(file, pagesReference, new LinkedHashMap<>(), pages, new HashSet<>());
        return pages;
    }

    private static void walk(PdfFile file, PdfReference nodeReference, Map<String, PdfValue> inherited, List<PageRef> pages, Set<Integer> visited) {
        ReaderGuard.ensureStack();
        if (!visited.add(nodeReference.objectNumber())) {
            return;
        }
        PdfDictionary node = file.dictionary(nodeReference);
        if (node == null) {
            return;
        }
        Map<String, PdfValue> merged = new LinkedHashMap<>(inherited);
        for (String key : INHERITABLE_KEYS) {
            PdfValue value = node.get(key);
            if (value != null) {
                merged.put(key, value);
            }
        }
        PdfArray kids = file.array(node.get("Kids"));
        if (kids != null) {
            for (PdfValue kid : kids.items()) {
                if (kid instanceof PdfReference child) {
                    walk(file, child, merged, pages, visited);
                }
            }
        } else {
            pages.add(new PageRef(nodeReference.objectNumber(), new PdfDictionary(merged)));
        }
    }

    public static byte[] readContents(PdfFile file, PdfDictionary page) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfValue contents = file.resolve(page.get("Contents"));
        if (contents instanceof PdfStreamValue stream) {
            output.writeBytes(file.decodeStream(stream));
        } else if (contents instanceof PdfArray array) {
            for (PdfValue item : array.items()) {
                PdfStreamValue itemStream = file.stream(item);
                if (itemStream != null) {
                    output.writeBytes(file.decodeStream(itemStream));
                    output.write('\n');
                }
            }
        }
        ReaderGuard.checkDecodedLength(output.size(), "PDF page content");
        return output.toByteArray();
    }
}
