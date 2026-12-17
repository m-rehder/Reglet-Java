package com.maganati.reglet.pdf;

import com.maganati.reglet.PageSize;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The pages of a PDF with their size, fonts and images, without reading the text. */
public record PdfInspection(List<PdfInspectedPage> pages) {
    public PdfInspection {
        pages = List.copyOf(pages);
    }

    public static PdfInspection read(InputStream input) throws IOException {
        return read(input, null);
    }

    public static PdfInspection read(InputStream input, PdfReadOptions options) throws IOException {
        Objects.requireNonNull(input, "input");
        return ReaderGuard.run("PDF", () -> inspect(ReaderGuard.readAllBounded(input, "PDF"), options != null ? options.password() : null));
    }

    static PdfInspection inspect(byte[] data, String password) {
        PdfFile file = PdfFile.load(data, password);
        PdfDocumentReader.ExtractionContext context = new PdfDocumentReader.ExtractionContext(file);
        List<PdfInspectedPage> result = new ArrayList<>();
        for (PdfDocumentReader.PageEntry page : PdfDocumentReader.pages(file)) {
            List<PdfStreamValue> images = new ArrayList<>();
            context.extractWithImages(page, images);
            PageSize size = PdfDocumentReader.readMediaBox(file, page.mediaBox());
            if (size == null) {
                size = PageSize.A4;
            }
            List<PdfInspectedImage> inspected = new ArrayList<>();
            for (PdfStreamValue image : images) {
                Long width = file.integer(image.dictionary().get("Width"));
                Long height = file.integer(image.dictionary().get("Height"));
                inspected.add(new PdfInspectedImage((int) (width != null ? width : 0), (int) (height != null ? height : 0)));
            }
            result.add(new PdfInspectedPage(size.width().points(), size.height().points(), inspectFonts(file, page.resources()), inspected));
        }
        return new PdfInspection(result);
    }

    // shortcut: fonts used only inside form XObjects are not listed; add them when a caller needs them.
    private static List<PdfInspectedFont> inspectFonts(PdfFile file, PdfDictionary resources) {
        List<PdfInspectedFont> fonts = new ArrayList<>();
        PdfDictionary fontDictionary = resources != null ? file.dictionary(resources.get("Font")) : null;
        if (fontDictionary == null) {
            return fonts;
        }
        List<Map.Entry<String, PdfValue>> entries = new ArrayList<>(fontDictionary.entries().entrySet());
        entries.sort(Map.Entry.comparingByKey());
        for (Map.Entry<String, PdfValue> entry : entries) {
            PdfDictionary font = file.dictionary(entry.getValue());
            if (font == null) {
                continue;
            }
            String subtype = Objects.requireNonNullElse(file.name(font.get("Subtype")), "");
            String name = Objects.requireNonNullElse(file.name(font.get("BaseFont")), "");
            boolean subset = name.length() > 7 && name.charAt(6) == '+' && name.substring(0, 6).chars().allMatch(ch -> ch >= 'A' && ch <= 'Z');
            PdfDictionary descriptorOwner = font;
            if (subtype.equals("Type0")) {
                PdfArray descendants = file.array(font.get("DescendantFonts"));
                if (descendants != null && !descendants.items().isEmpty()) {
                    descriptorOwner = file.dictionary(descendants.items().get(0));
                }
            }
            PdfDictionary descriptor = descriptorOwner != null ? file.dictionary(descriptorOwner.get("FontDescriptor")) : null;
            boolean embedded = subtype.equals("Type3")
                    || (descriptor != null && (descriptor.get("FontFile") != null || descriptor.get("FontFile2") != null || descriptor.get("FontFile3") != null));
            fonts.add(new PdfInspectedFont(subset ? name.substring(7) : name, subtype, embedded, subset));
        }
        return fonts;
    }
}
