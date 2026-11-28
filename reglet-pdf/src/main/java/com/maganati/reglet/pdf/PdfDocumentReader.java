package com.maganati.reglet.pdf;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentFormatReader;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.internal.BidiClass;
import com.maganati.reglet.internal.BidiData;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.RunFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads PDF files: the text of the pages as paragraphs (optionally with recovered headings, lists, tables, images and
 * formulas), the metadata, the annotations and the plain text per page.
 */
public final class PdfDocumentReader implements DocumentFormatReader {
    private static final int MAX_PAGE_TREE_DEPTH = 256;
    private static final double MAX_PAGE_EXTENT = 14_400;
    private static final Set<String> STANDARD_INFO_KEYS = Set.of("Title", "Author", "Subject", "Keywords", "Creator", "Producer", "CreationDate", "ModDate", "Trapped");

    /** Creates the reader. */
    public PdfDocumentReader() {}

    @Override
    public ReadResult read(InputStream input) throws IOException {
        return read(input, PdfReadOptions.DEFAULT);
    }

    /** Reads a PDF with the given options (password, structure recovery). */
    public ReadResult read(InputStream input, PdfReadOptions options) throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(options, "options");
        Cancellation.check();
        return ReaderGuard.run("PDF", () -> readCore(input, options.password(), options.recoverStructure(), options.recoverStructure() && options.recoverFormulas()));
    }

    /** The plain text of every page, line by line. */
    public List<String> readPageTexts(InputStream input) throws IOException {
        return readPageTexts(input, PdfReadOptions.DEFAULT);
    }

    /** The plain text of every page, line by line. */
    public List<String> readPageTexts(InputStream input, PdfReadOptions options) throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(options, "options");
        Cancellation.check();
        return ReaderGuard.run("PDF", () -> readPageTextsCore(input, options.password()));
    }

    /** The sticky notes, highlights, stamps and free text boxes of the pages. */
    public List<PdfAnnotation> readAnnotations(InputStream input) throws IOException {
        return readAnnotations(input, PdfReadOptions.DEFAULT);
    }

    /** The sticky notes, highlights, stamps and free text boxes of the pages. */
    public List<PdfAnnotation> readAnnotations(InputStream input, PdfReadOptions options) throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(options, "options");
        Cancellation.check();
        return ReaderGuard.run("PDF", () -> readAnnotationsCore(input, options.password()));
    }

    /** The pages of the file in order; throws when the catalog or page tree is missing. */
    static List<PageEntry> pages(PdfFile file) {
        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        PdfDictionary pagesRoot = catalog != null ? file.dictionary(catalog.get("Pages")) : null;
        if (pagesRoot == null) {
            throw new DocumentValidationException("PDF catalog or page tree is missing.");
        }
        List<PageEntry> pages = new ArrayList<>();
        collectPages(file, pagesRoot, new PageEntry(pagesRoot, null, null), pages, Collections.newSetFromMap(new IdentityHashMap<>()), 0);
        return pages;
    }

    private static List<PdfAnnotation> readAnnotationsCore(InputStream input, String password) throws IOException {
        byte[] data = ReaderGuard.readAllBounded(input, "PDF");
        PdfFile file = PdfFile.load(data, password);
        List<PageEntry> pages = pages(file);
        List<PdfAnnotation> result = new ArrayList<>();
        for (int index = 0; index < pages.size(); index++) {
            Cancellation.check();
            PdfArray annots = file.array(pages.get(index).page().get("Annots"));
            if (annots == null) {
                continue;
            }
            for (PdfValue item : annots.items()) {
                PdfDictionary annot = file.dictionary(item);
                PdfAnnotation annotation = annot != null ? readAnnotation(file, annot, index + 1) : null;
                if (annotation != null) {
                    result.add(annotation);
                }
            }
        }
        return result;
    }

    private static PdfAnnotation readAnnotation(PdfFile file, PdfDictionary annot, int page) {
        String subtype = file.name(annot.get("Subtype"));
        PdfAnnotationKind kind = subtype == null ? null : switch (subtype) {
            case "Text" -> PdfAnnotationKind.TEXT;
            case "Highlight" -> PdfAnnotationKind.HIGHLIGHT;
            case "Stamp" -> PdfAnnotationKind.STAMP;
            case "FreeText" -> PdfAnnotationKind.FREE_TEXT;
            default -> null;
        };
        PdfArray rect = file.array(annot.get("Rect"));
        if (kind == null || rect == null || rect.items().size() != 4) {
            return null;
        }
        List<Double> numbers = rect.items().stream().map(file::number).toList();
        if (numbers.stream().anyMatch(Objects::isNull)) {
            return null;
        }
        double x1 = numbers.get(0);
        double y1 = numbers.get(1);
        double x2 = numbers.get(2);
        double y2 = numbers.get(3);
        return new PdfAnnotation().withKind(kind).withPage(page).withX(Math.min(x1, x2)).withY(Math.min(y1, y2)).withWidth(Math.max(Math.abs(x2 - x1), 0.01))
                .withHeight(Math.max(Math.abs(y2 - y1), 0.01)).withContent(readAnnotationText(file, annot.get("Contents"))).withAuthor(readAnnotationText(file, annot.get("T")))
                .withSubject(readAnnotationText(file, annot.get("Subj"))).withColor(readAnnotationColor(file, annot.get("C"))).withIcon(file.name(annot.get("Name")));
    }

    private static String readAnnotationText(PdfFile file, PdfValue value) {
        return file.resolve(value) instanceof PdfString text ? PdfTextString.decode(text.bytes()) : null;
    }

    private static Color readAnnotationColor(PdfFile file, PdfValue value) {
        PdfArray color = file.array(value);
        if (color == null || color.items().size() != 3) {
            return null;
        }
        List<Double> components = color.items().stream().map(file::number).toList();
        if (components.stream().anyMatch(Objects::isNull)) {
            return null;
        }
        return Color.fromRgb(channel(components.get(0)), channel(components.get(1)), channel(components.get(2)));
    }

    private static int channel(double value) {
        return (int) Math.clamp(Math.rint(value * 255), 0, 255);
    }

    private static List<String> readPageTextsCore(InputStream input, String password) throws IOException {
        byte[] data = ReaderGuard.readAllBounded(input, "PDF");
        PdfFile file = PdfFile.load(data, password);
        List<PageEntry> pages = pages(file);
        ExtractionContext context = new ExtractionContext(file);
        List<String> texts = new ArrayList<>(pages.size());
        for (PageEntry page : pages) {
            Cancellation.check();
            texts.add(buildPageText(context.extract(page).segments()));
        }
        return texts;
    }

    static String buildPageText(List<PdfTextSegment> segments) {
        if (segments.isEmpty()) {
            return "";
        }
        // Group the segments into lines by their baseline y, top to bottom and left to right within a line (AC05).
        List<List<PdfTextSegment>> lines = new ArrayList<>();
        List<PdfTextSegment> byY = new ArrayList<>(segments);
        byY.sort(Comparator.comparingDouble(PdfTextSegment::y).reversed());
        for (PdfTextSegment segment : byY) {
            double tolerance = Math.max(1, segment.size() * 0.3);
            List<PdfTextSegment> line = lines.isEmpty() ? null : lines.get(lines.size() - 1);
            if (line != null && Math.abs(line.get(0).y() - segment.y()) <= tolerance) {
                line.add(segment);
            } else {
                List<PdfTextSegment> next = new ArrayList<>();
                next.add(segment);
                lines.add(next);
            }
        }
        StringBuilder builder = new StringBuilder();
        for (List<PdfTextSegment> line : lines) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            StringBuilder text = new StringBuilder();
            PdfTextSegment previous = null;
            List<PdfTextSegment> byX = new ArrayList<>(line);
            byX.sort(Comparator.comparingDouble(PdfTextSegment::x));
            for (PdfTextSegment segment : byX) {
                if (previous != null && needsSpace(previous, segment)) {
                    text.append(' ');
                }
                text.append(segment.text());
                previous = segment;
            }
            String lineText = text.toString();
            builder.append(isReversibleRightToLeft(lineText) ? reverseTextElements(lineText) : lineText);
        }
        return builder.toString();
    }

    static boolean isReversibleRightToLeft(String text) {
        boolean strongRightToLeft = false;
        for (int codePoint : TextShaper.codePoints(text)) {
            BidiClass type = BidiData.bidiClass(codePoint);
            if (type == BidiClass.L) {
                return false;
            }
            if (type == BidiClass.R || type == BidiClass.AL) {
                strongRightToLeft = true;
            }
        }
        return strongRightToLeft;
    }

    private static boolean isNumberCharacter(char value) {
        return Character.isDigit(value) || value == '.' || value == ',' || value == '-' || value == '+' || value == '%';
    }

    static String reverseTextElements(String text) {
        List<String> elements = new ArrayList<>(PdfPageRenderer.textElements(text));
        Collections.reverse(elements);
        String reversed = String.join("", elements);
        StringBuilder builder = new StringBuilder(reversed.length());
        for (int index = 0; index < reversed.length();) {
            if (!isNumberCharacter(reversed.charAt(index))) {
                builder.append(reversed.charAt(index++));
                continue;
            }
            int start = index;
            while (index < reversed.length() && isNumberCharacter(reversed.charAt(index))) {
                index++;
            }
            for (int numberIndex = index - 1; numberIndex >= start; numberIndex--) {
                builder.append(reversed.charAt(numberIndex));
            }
        }
        return builder.toString();
    }

    private static ReadResult readCore(InputStream input, String password, boolean recover, boolean formulas) throws IOException {
        byte[] data = ReaderGuard.readAllBounded(input, "PDF");
        PdfFile file = PdfFile.load(data, password);
        List<ReadWarning> warnings = new ArrayList<>();
        DocumentMetadata metadata = readMetadata(file);
        List<NumberingDefinition> numbering = new ArrayList<>();
        List<Section> sections = readPages(file, warnings, recover, formulas, numbering);
        if (sections.isEmpty()) {
            sections.add(new Section(List.of()));
        }
        return new ReadResult(new PortableDocument(metadata, sections).withNumbering(numbering), warnings);
    }

    private static DocumentMetadata readMetadata(PdfFile file) {
        PdfDictionary info = file.dictionary(file.trailer().get("Info"));
        if (info == null) {
            return new DocumentMetadata();
        }
        List<String> keywords = null;
        String keywordText = pdfText(file, info.get("Keywords"));
        if (keywordText != null && !NetText.trim(keywordText).isEmpty()) {
            keywords = new ArrayList<>();
            for (String part : keywordText.split(",", -1)) {
                String trimmed = NetText.trim(part);
                if (!trimmed.isEmpty()) {
                    keywords.add(trimmed);
                }
            }
        }
        Map<String, String> customProperties = null;
        for (Map.Entry<String, PdfValue> entry : info.entries().entrySet()) {
            String text = STANDARD_INFO_KEYS.contains(entry.getKey()) ? null : pdfText(file, entry.getValue());
            if (text == null) {
                continue;
            }
            if (customProperties == null) {
                customProperties = new LinkedHashMap<>();
            }
            customProperties.put(entry.getKey(), text);
        }
        return new DocumentMetadata().withTitle(pdfText(file, info.get("Title"))).withAuthor(pdfText(file, info.get("Author"))).withCreator(pdfText(file, info.get("Creator")))
                .withSubject(pdfText(file, info.get("Subject"))).withKeywords(keywords).withCreated(parsePdfDate(pdfText(file, info.get("CreationDate"))))
                .withCustomProperties(customProperties);
    }

    private static List<Section> readPages(PdfFile file, List<ReadWarning> warnings, boolean recover, boolean formulas, List<NumberingDefinition> numbering) {
        List<PageEntry> pages = pages(file);
        ExtractionContext context = new ExtractionContext(file);
        List<Section> sections = new ArrayList<>();
        List<List<PdfReaderLine>> pageLines = new ArrayList<>();
        List<PageSize> pageSizes = new ArrayList<>();
        for (PageEntry page : pages) {
            Cancellation.check();
            List<PdfStreamValue> imageStreams = new ArrayList<>();
            PdfTextExtractor.Result extracted = recover ? context.extractWithImages(page, imageStreams) : context.extract(page);
            List<PdfTextSegment> segments = extracted.segments();
            if (extracted.hadUnmappedGlyphs() && warnings.stream().noneMatch(warning -> warning.message().contains("ToUnicode"))) {
                warnings.add(new ReadWarning("PDF: characters without a ToUnicode mapping were replaced with U+FFFD."));
            }
            PageSize mediaBox = readMediaBox(file, page.mediaBox());
            if (mediaBox == null && page.mediaBox() != null && warnings.stream().noneMatch(warning -> warning.message().contains("MediaBox"))) {
                warnings.add(new ReadWarning("PDF: a page has an invalid /MediaBox (empty or larger than " + com.maganati.reglet.internal.NetFormat.roundTrip(MAX_PAGE_EXTENT) + " units); A4 is used."));
            }
            PageSize size = mediaBox != null ? mediaBox : PageSize.A4;
            List<PdfTextSegment> textual = segments.stream().filter(segment -> !segment.rule() && !segment.path()).toList();
            if (recover && textual.stream().allMatch(segment -> segment.image() >= 0) && !textual.isEmpty()
                    && warnings.stream().noneMatch(warning -> warning.message().contains("OCR"))) {
                warnings.add(new ReadWarning("PDF: a page consists of images only (a scan?); there is no OCR, so no text is recovered."));
            }
            if (recover) {
                if (segments.stream().anyMatch(PdfTextSegment::rotated) && warnings.stream().noneMatch(warning -> warning.message().contains("rotated"))) {
                    warnings.add(new ReadWarning("PDF: rotated text (a margin stamp, a sideways label) was left out when recovering the structure."));
                }
                if (formulas) {
                    segments = PdfFormulaRecovery.resolveOperatorShapes(segments);
                }
                List<PdfReaderLine> lines = PdfStructureRecovery.buildPageLines(
                        new ArrayList<>(segments.stream().filter(segment -> segment.image() < 0 && !segment.rotated() && !segment.rule() && !segment.path()).toList()),
                        size.width().points(), warnings);
                Map<Integer, ImageBlock> decoded = new HashMap<>();
                for (PdfTextSegment segment : segments) {
                    if (segment.image() < 0) {
                        continue;
                    }
                    ImageBlock image;
                    if (decoded.containsKey(segment.image())) {
                        image = decoded.get(segment.image());
                    } else {
                        image = PdfImageRecovery.decode(file, imageStreams.get(segment.image()), warnings);
                        decoded.put(segment.image(), image);
                    }
                    if (image != null) {
                        PdfReaderLine line = new PdfReaderLine(segment.y(), segment.size(), new ArrayList<>());
                        line.segments.add(segment);
                        line.image = new ImageBlock(image.data(), image.mediaType()).withWidth(Length.fromPoints(Math.max(1, segment.endX() - segment.x())))
                                .withHeight(Length.fromPoints(Math.max(1, segment.size())));
                        lines.add(line);
                    }
                }
                // Text lines keep their order (a column page is left column, then right column); images go in by height.
                List<PdfReaderLine> ordered = new ArrayList<>(lines.stream().filter(line -> line.image == null).toList());
                List<PdfReaderLine> pictures = new ArrayList<>(lines.stream().filter(line -> line.image != null).toList());
                pictures.sort(Comparator.comparingDouble((PdfReaderLine line) -> line.y).reversed());
                for (PdfReaderLine picture : pictures) {
                    int at = -1;
                    for (int i = 0; i < ordered.size(); i++) {
                        if (ordered.get(i).image == null && ordered.get(i).y < picture.y) {
                            at = i;
                            break;
                        }
                    }
                    int after = -1;
                    for (int i = ordered.size() - 1; i >= 0; i--) {
                        if (ordered.get(i).image != null) {
                            after = i;
                            break;
                        }
                    }
                    ordered.add(at < 0 ? ordered.size() : Math.max(at, after + 1), picture);
                }
                if (formulas) {
                    ordered = PdfFormulaRecovery.recoverFormulas(ordered, segments.stream().filter(PdfTextSegment::rule).toList(),
                            segments.stream().filter(segment -> (segment.path() && (segment.text().isEmpty() || segment.text().equals("|"))) || segment.image() >= 0).toList(),
                            warnings);
                }
                pageLines.add(ordered);
                pageSizes.add(size);
                sections.add(new Section(List.of()).withPageSize(size).withMargins(PageMargins.NORMAL));
                continue;
            }
            sections.add(new Section(buildBlocks(buildLines(segments))).withPageSize(size).withMargins(PageMargins.NORMAL));
        }
        if (recover) {
            List<Block> recovered = new PdfStructureRecovery.Recovery(pageLines, pageSizes, warnings, numbering).run();
            if (new LinkedHashSet<>(pageSizes).size() > 1) {
                warnings.add(new ReadWarning("PDF: the pages have different sizes; the recovered document uses the size of the first page."));
            }
            // One flowing section: the page boundaries of the PDF are not page breaks of the document.
            sections.clear();
            sections.add(new Section(recovered).withPageSize(!pageSizes.isEmpty() ? pageSizes.get(0) : PageSize.A4).withMargins(PageMargins.NORMAL));
        }
        return sections;
    }

    /** A page and its inherited resources and media box. */
    record PageEntry(PdfDictionary page, PdfDictionary resources, PdfValue mediaBox) {}

    static void collectPages(PdfFile file, PdfDictionary node, PageEntry inherited, List<PageEntry> pages, Set<PdfDictionary> visited, int depth) {
        // A page tree with a cycle or extreme depth would otherwise blow the stack.
        if (depth > MAX_PAGE_TREE_DEPTH) {
            throw new DocumentValidationException("The PDF page tree is nested too deeply.");
        }
        if (!visited.add(node)) {
            throw new DocumentValidationException("The PDF page tree contains a cycle.");
        }
        PdfDictionary resources = file.dictionary(node.get("Resources"));
        PageEntry entry = new PageEntry(node, resources != null ? resources : inherited.resources(), node.get("MediaBox") != null ? node.get("MediaBox") : inherited.mediaBox());
        if ("Page".equals(file.name(node.get("Type"))) || node.get("Kids") == null) {
            pages.add(entry);
            return;
        }
        PdfArray kids = file.array(node.get("Kids"));
        if (kids == null) {
            return;
        }
        for (PdfValue kid : kids.items()) {
            PdfDictionary child = file.dictionary(kid);
            if (child != null) {
                collectPages(file, child, entry, pages, visited, depth + 1);
            }
        }
    }

    /** Extracts the text of pages and caches the font decoders. */
    static final class ExtractionContext {
        private final PdfFile file;
        private final Map<PdfDictionary, PdfFontDecoder> decoders = new IdentityHashMap<>();
        private List<PdfStreamValue> images;
        private final Map<PdfStreamValue, Integer> imageIndex = new IdentityHashMap<>();

        ExtractionContext(PdfFile file) {
            this.file = file;
        }

        PdfTextExtractor.Result extract(PageEntry page) {
            return PdfTextExtractor.extract(readContents(file, page.page()), fonts(page.resources()), forms(page.resources(), false), null);
        }

        private Function<String, Integer> imageLookup(PdfDictionary resources) {
            return name -> {
                PdfDictionary xobjects = resources != null ? file.dictionary(resources.get("XObject")) : null;
                PdfStreamValue stream = xobjects != null ? file.stream(xobjects.get(name)) : null;
                if (images == null || stream == null || !"Image".equals(file.name(stream.dictionary().get("Subtype")))) {
                    return null;
                }
                Integer index = imageIndex.get(stream);
                if (index == null) {
                    index = images.size();
                    images.add(stream);
                    imageIndex.put(stream, index);
                }
                return index;
            };
        }

        PdfTextExtractor.Result extractWithImages(PageEntry page, List<PdfStreamValue> pageImages) {
            images = pageImages;
            imageIndex.clear();
            return PdfTextExtractor.extract(readContents(file, page.page()), fonts(page.resources()), forms(page.resources(), true), imageLookup(page.resources()));
        }

        Map<String, PdfFontDecoder> fonts(PdfDictionary resources) {
            Map<String, PdfFontDecoder> fonts = new HashMap<>();
            PdfDictionary fontDictionary = resources != null ? file.dictionary(resources.get("Font")) : null;
            if (fontDictionary == null) {
                return fonts;
            }
            for (Map.Entry<String, PdfValue> entry : fontDictionary.entries().entrySet()) {
                PdfDictionary font = file.dictionary(entry.getValue());
                if (font != null) {
                    fonts.put(entry.getKey(), decoders.computeIfAbsent(font, key -> PdfFontDecoder.create(file, key)));
                }
            }
            return fonts;
        }

        private Function<String, PdfTextExtractor.FormXObject> forms(PdfDictionary resources, boolean withImages) {
            return name -> {
                PdfDictionary xobjects = resources != null ? file.dictionary(resources.get("XObject")) : null;
                PdfStreamValue stream = xobjects != null ? file.stream(xobjects.get(name)) : null;
                if (stream == null || !"Form".equals(file.name(stream.dictionary().get("Subtype")))) {
                    return null;
                }
                // A form without own resources uses those of the page (PDF 1.1 behavior).
                PdfDictionary own = file.dictionary(stream.dictionary().get("Resources"));
                PdfDictionary formResources = own != null ? own : resources;
                PdfArray matrixArray = file.array(stream.dictionary().get("Matrix"));
                double[] matrix = matrixArray != null ? matrixArray.items().stream().mapToDouble(item -> {
                    Double value = file.number(item);
                    return value != null ? value : 0;
                }).toArray() : new double[0];
                return new PdfTextExtractor.FormXObject(file.decodeStream(stream), fonts(formResources), forms(formResources, withImages), matrix,
                        withImages ? imageLookup(formResources) : null);
            };
        }
    }

    static byte[] readContents(PdfFile file, PdfDictionary page) {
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

    static PageSize readMediaBox(PdfFile file, PdfValue mediaBox) {
        PdfArray box = file.array(mediaBox);
        if (box == null || box.items().size() != 4) {
            return null;
        }
        double[] values = new double[4];
        for (int index = 0; index < 4; index++) {
            Double number = file.number(box.items().get(index));
            if (number == null) {
                return null;
            }
            values[index] = number;
        }
        double width = Math.abs(values[2] - values[0]);
        double height = Math.abs(values[3] - values[1]);
        return width > 0 && width <= MAX_PAGE_EXTENT && height > 0 && height <= MAX_PAGE_EXTENT ? new PageSize(Length.fromPoints(width), Length.fromPoints(height)) : null;
    }

    private record LineGroup(double y, double size, List<PdfTextSegment> members) {}

    static List<PdfReaderLine> buildLines(List<PdfTextSegment> segments) {
        // Pieces on nearly the same height form a line; superscripts and subscripts belong to it.
        List<LineGroup> groups = new ArrayList<>();
        List<PdfTextSegment> sorted = new ArrayList<>(segments);
        sorted.sort(Comparator.comparingDouble(PdfTextSegment::y).reversed().thenComparingDouble(PdfTextSegment::x));
        for (PdfTextSegment segment : sorted) {
            LineGroup group = groups.isEmpty() ? null : groups.get(groups.size() - 1);
            if (group != null && Math.abs(group.y() - segment.y()) <= Math.max(1, Math.max(segment.size(), group.size()) * 0.5)) {
                group.members().add(segment);
                // The baseline of a line is the one of its largest piece, not of a superscript.
                if (segment.size() > group.size()) {
                    groups.set(groups.size() - 1, new LineGroup(segment.y(), segment.size(), group.members()));
                }
            } else {
                List<PdfTextSegment> members = new ArrayList<>();
                members.add(segment);
                groups.add(new LineGroup(segment.y(), segment.size(), members));
            }
        }
        List<PdfReaderLine> lines = new ArrayList<>();
        for (LineGroup group : groups) {
            List<PdfTextSegment> ordered = new ArrayList<>(group.members());
            ordered.sort(Comparator.comparingDouble(PdfTextSegment::x)); // stable: ties keep the content order
            PdfTextSegment main = ordered.get(0);
            for (PdfTextSegment member : ordered) {
                if (member.size() > main.size()) {
                    main = member;
                }
            }
            List<TextRun> runs = new ArrayList<>();
            runs.add(new TextRun(ordered.get(0).text()).withBold(ordered.get(0).bold()).withItalic(ordered.get(0).italic()));
            PdfReaderLine line = new PdfReaderLine(main.y(), main.size(), runs);
            line.last = ordered.get(0);
            line.segments.add(ordered.get(0));
            for (PdfTextSegment segment : ordered.subList(1, ordered.size())) {
                if (needsSpace(line.last, segment)) {
                    line.runs.add(new TextRun(" "));
                }
                line.runs.add(new TextRun(segment.text()).withBold(segment.bold()).withItalic(segment.italic()));
                line.last = segment;
                line.segments.add(segment);
            }
            lines.add(line);
        }
        for (PdfReaderLine line : lines) {
            String text = line.runs.stream().map(TextRun::text).reduce("", String::concat);
            if (!isReversibleRightToLeft(text)) {
                continue;
            }
            Collections.reverse(line.runs);
            for (int index = 0; index < line.runs.size(); index++) {
                TextRun run = line.runs.get(index);
                line.runs.set(index, RunFormat.of(run).toRun(reverseTextElements(run.text()), run.characterStyleName()));
            }
        }
        return lines;
    }

    static String textOf(PdfReaderLine line) {
        StringBuilder builder = new StringBuilder();
        line.runs.forEach(run -> builder.append(run.text()));
        return builder.toString();
    }

    static List<Block> buildBlocks(List<PdfReaderLine> lines) {
        List<Block> blocks = new ArrayList<>();
        List<Inline> paragraph = new ArrayList<>();
        PdfReaderLine previous = null;
        for (PdfReaderLine line : lines) {
            if (previous != null) {
                double delta = previous.y - line.y;
                double limit = 1.3 * Math.max(previous.size, line.size);
                if (Math.abs(previous.size - line.size) > 0.75 || delta < 0 || delta > limit) {
                    blocks.add(new Paragraph(paragraph));
                    paragraph = new ArrayList<>();
                } else {
                    String previousText = textOf(previous);
                    String nextText = textOf(line);
                    if (previousText.endsWith("-") && !nextText.isEmpty() && Character.isLetterOrDigit(nextText.charAt(0))) {
                        removeTrailingHyphen(paragraph);
                    } else if (!previousText.endsWith(" ") && !nextText.startsWith(" ")) {
                        paragraph.add(new TextRun(" "));
                    }
                }
            }
            paragraph.addAll(line.runs);
            previous = line;
        }
        if (!paragraph.isEmpty()) {
            blocks.add(new Paragraph(paragraph));
        }
        return blocks;
    }

    static void removeTrailingHyphen(List<Inline> inlines) {
        for (int index = inlines.size() - 1; index >= 0; index--) {
            if (!(inlines.get(index) instanceof TextRun run)) {
                continue;
            }
            String text = run.text();
            if (text.isEmpty()) {
                continue;
            }
            if (!text.endsWith("-")) {
                return;
            }
            String trimmed = text.substring(0, text.length() - 1);
            int end = trimmed.length();
            while (end > 0 && trimmed.charAt(end - 1) == ' ') {
                end--;
            }
            trimmed = trimmed.substring(0, end);
            if (trimmed.isEmpty()) {
                inlines.remove(index);
            } else {
                inlines.set(index, RunFormat.of(run).toRun(trimmed, run.characterStyleName()));
            }
            return;
        }
    }

    static boolean needsSpace(PdfTextSegment previous, PdfTextSegment next) {
        if (previous.text().endsWith(" ") || next.text().startsWith(" ")) {
            return false;
        }
        double gap = next.x() - previous.endX();
        double size = Math.max(1, Math.min(previous.size(), next.size()));
        return gap > size * 0.15 || next.x() < previous.x() - (size * 0.5);
    }

    private static String pdfText(PdfFile file, PdfValue value) {
        return file.resolve(value) instanceof PdfString text ? PdfTextString.decode(text.bytes()) : null;
    }

    private static final Pattern PDF_DATE = Pattern.compile("(\\d{4})(?:(\\d{2})(?:(\\d{2})(?:(\\d{2})(?:(\\d{2})(\\d{2})?)?)?)?)?([+-]\\d{2}:\\d{2})?");

    /** C# {@code DateTimeOffset.TryParseExact} with the formats of a PDF date, adjusted to UTC. */
    static OffsetDateTime parsePdfDate(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        String text = value.startsWith("D:") ? value.substring(2) : value;
        int utc = text.indexOf('Z');
        if (utc >= 0) {
            text = text.substring(0, utc);
        }
        // "+01'00'" (PDF) → "+01:00"; a trailing apostrophe is optional.
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '\'') {
            end--;
        }
        text = text.substring(0, end).replace('\'', ':');
        Matcher matcher = PDF_DATE.matcher(text);
        if (!matcher.matches()) {
            return null;
        }
        boolean hasZone = matcher.group(7) != null;
        // The zone needs minutes at least ("yyyyMMddHHmmzzz"); seconds without minutes are no format.
        if (hasZone && matcher.group(5) == null) {
            return null;
        }
        try {
            int year = Integer.parseInt(matcher.group(1));
            int month = matcher.group(2) != null ? Integer.parseInt(matcher.group(2)) : 1;
            int day = matcher.group(3) != null ? Integer.parseInt(matcher.group(3)) : 1;
            int hour = matcher.group(4) != null ? Integer.parseInt(matcher.group(4)) : 0;
            int minute = matcher.group(5) != null ? Integer.parseInt(matcher.group(5)) : 0;
            int second = matcher.group(6) != null ? Integer.parseInt(matcher.group(6)) : 0;
            ZoneOffset offset = hasZone ? ZoneOffset.of(matcher.group(7)) : ZoneOffset.UTC;
            return OffsetDateTime.of(LocalDateTime.of(year, month, day, hour, minute, second), offset).withOffsetSameInstant(ZoneOffset.UTC);
        } catch (java.time.DateTimeException | NumberFormatException exception) {
            return null;
        }
    }
}
