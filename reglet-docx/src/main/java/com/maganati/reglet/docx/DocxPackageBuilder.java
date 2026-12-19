package com.maganati.reglet.docx;

import com.maganati.reglet.*;
import com.maganati.reglet.internal.*;
import com.maganati.reglet.internal.xml.*;
import com.maganati.reglet.fonts.FontCollection;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Builds the DOCX OPC package from a {@link PortableDocument}. */
final class DocxPackageBuilder {
    /** The report for a note in a header or footer, which is written as text. */
    private static final String BAND_NOTE_MESSAGE =
            "DOCX: a note in a header or footer is written as text; Word has no notes in a band "
            + "and LibreOffice cannot read a note reference in a header or footer part.";

    private static final String W = DocxConstants.WORDPROCESSING_ML;
    private static final XNamespace WNS = XNamespace.get(W);
    private static final XNamespace RNS = XNamespace.get(DocxConstants.RELATIONSHIPS);

    private DocxPackageBuilder() {}

    /** Header/footer variant in WordprocessingML. */
    enum DocxBand {
        HEADER, FOOTER, HEADER_FIRST, FOOTER_FIRST, HEADER_EVEN, FOOTER_EVEN,
    }

    /** A band of one section. */
    record BandKey(int sectionIndex, DocxBand band) {}

    private static XName w(String name) {
        return WNS.name(name);
    }

    @SuppressWarnings("try") // the scope only restores the style names on close
    static void build(PortableDocument document, OutputStream output, DocxWriteOptions options, UnsupportedFeatureHandler handler) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(handler, "handler");

        Cancellation.check();
        DocumentLimits.enforce(document, options.limits());

        // OF-C03: an internal link or a page reference whose bookmark is missing, or that points into a header or
        // footer, is written as it is but leads nowhere; the library says so in the write warnings.
        for (ReferenceScan.UnresolvedReference reference : ReferenceScan.find(document)) {
            handler.report("DOCX: " + reference.message());
        }

        try (DocxStyleNames.Scope styleNames = DocxStyleNames.use(document);
                OpcPackageWriter opc = new OpcPackageWriter(output, options.invalidXmlCharacters(), "DOCX")) {
            buildPackage(opc, document, options, handler);
        }
    }

    private static void buildPackage(OpcPackageWriter opc, PortableDocument document, DocxWriteOptions options, UnsupportedFeatureHandler handler) {
        registerParts(opc, document.metadata().macroProject() != null);
        registerRelationships(opc);

        Map<String, String> customProperties = document.metadata().customProperties();
        if (customProperties != null && !customProperties.isEmpty()) {
            opc.addOverride(DocxConstants.CUSTOM_PROPERTIES_PART, DocxConstants.CUSTOM_PROPERTIES_CONTENT_TYPE);
            opc.addRelationship("", new OpcRelationship("rId4", DocxConstants.CUSTOM_PROPERTIES_RELATIONSHIP, DocxConstants.CUSTOM_PROPERTIES_PART));
        }

        MediaRegistry media = new MediaRegistry(opc, options.limits(), document.sourcePackage());
        int[] next = new int[1];
        Map<ImageBlock, String> bodyImages = registerImages(opc, document, media, next);
        Map<String, String> hyperlinks = registerHyperlinks(opc, document, next);
        Map<BandKey, HeaderFooterResource> headerFooters = registerHeadersFooters(opc, document, media, next);
        InvalidXmlCharacterBehavior xmlBehavior = options.invalidXmlCharacters();
        Map<Chart, String> charts = registerCharts(opc, document, xmlBehavior, next);
        Map<EmbeddedObject, DocxEmbeddedObjects.Parts> embeddedObjects = DocxEmbeddedObjects.register(opc, document, handler, next);
        boolean evenAndOddHeaders = document.sections().stream().anyMatch(section -> section.evenHeader() != null || section.evenFooter() != null);

        // AF08: keep the source numbering definitions. The generated lists are placed above the source maxima so
        // they never collide with a preserved numId/abstractNumId.
        SourceNumbering sourceNumbering = readSourceNumbering(document.sourcePackage());
        SourceDocumentInfo sourceDocument = readSourceDocument(document.sourcePackage());
        // OF-B08: the band parts the source sections reference.
        Map<BandKey, SourceBand> sourceBands = readSourceBands(document, sourceDocument.body());
        int firstNumId = sourceNumbering != null ? nextId(sourceNumbering.maxNumId(), "numId") : 1;
        int firstAbstractNumId = sourceNumbering != null ? nextId(sourceNumbering.maxAbstractNumId(), "abstractNumId") : 0;

        // AF06: generated drawing and bookmark ids start above the source maxima.
        int firstDrawingId = nextId(Math.max(sourceDocument.maxDrawingId(), bandMaxDrawingId(sourceBands.values())), "drawing ID");
        int firstBookmarkId = nextId(Math.max(sourceDocument.maxBookmarkId(), bandMaxBookmarkId(sourceBands.values())), "bookmark ID");
        DocxWriteContext context = new DocxWriteContext(bodyImages, xmlBehavior, handler, firstNumId, firstDrawingId, firstBookmarkId,
                hyperlinks, new NumberingLookup(document.numbering()), 1, 1, 1, 1, 1);
        // AJ02: the general fields without a cached result are calculated.
        BookmarkScan.BookmarkInfo bookmarks = BookmarkScan.collect(document);
        context.chartRelationships = charts;
        context.objectParts = embeddedObjects;
        context.bookmarkRanges = bookmarks.rangeNames();
        context.editableRanges = options.editableRanges() == null ? Set.of() : new LinkedHashSet<>(options.editableRanges());
        for (String name : context.editableRanges) {
            if (!bookmarks.rangeNames().contains(name)) {
                handler.report("DOCX: there is no bookmark range '" + name + "' to leave editable.");
            }
        }
        context.fields = FieldContext.fromMetadata(document.metadata()).withBookmarks(bookmarks.texts());
        context.characterStyles = document.characterStyles();
        context.styles = document.styles();
        context.sourceStyles = document.sourceStyles() != null ? document.sourceStyles() : List.of();
        // A note inside a header or footer stays text (see NoteScan.text).
        context.prepareNotes(NoteScan.collectBody(document));
        if (!NoteScan.collectBands(document).isEmpty()) {
            handler.report(BAND_NOTE_MESSAGE);
        }

        context.prepareHeadings(document);

        if (context.hasFootnotes()) {
            opc.addOverride(DocxConstants.FOOTNOTES_PART, DocxConstants.FOOTNOTES_CONTENT_TYPE);
            opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship("rId" + next[0]++, DocxConstants.FOOTNOTES_RELATIONSHIP, "footnotes.xml"));
        }

        NoteTargets footnoteLinks = registerNoteTargets(opc, DocxConstants.FOOTNOTES_PART, context.footnotes(), media);
        NoteTargets endnoteLinks = registerNoteTargets(opc, DocxConstants.ENDNOTES_PART, context.endnotes(), media);

        if (context.hasEndnotes()) {
            opc.addOverride(DocxConstants.ENDNOTES_PART, DocxConstants.ENDNOTES_CONTENT_TYPE);
            opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship("rId" + next[0]++, DocxConstants.ENDNOTES_RELATIONSHIP, "endnotes.xml"));
        }

        MarkScan.MarkInfo<TrackedChange> revisionInfo = MarkScan.revisions(document);
        DocxRevisions.prepare(context, revisionInfo);
        if (revisionInfo.elsewhere() > 0) {
            handler.report("DOCX: a tracked change in a header, footer or note is not written.");
        }

        MarkScan.MarkInfo<Comment> commentInfo = MarkScan.comments(document);
        DocxComments.prepare(context, commentInfo);
        if (commentInfo.elsewhere() > 0) {
            handler.report("DOCX: a comment in a header, footer or note is not written; Word has no comments there.");
        }

        TableScan.reportEmptyTables(document, handler, "DOCX");

        boolean needsExtendedComments = !commentInfo.body().isEmpty() && DocxComments.needsExtended(commentInfo.body());
        if (!commentInfo.body().isEmpty()) {
            opc.addOverride(DocxConstants.COMMENTS_PART, DocxConstants.COMMENTS_CONTENT_TYPE);
            opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship("rId" + next[0]++, DocxConstants.COMMENTS_RELATIONSHIP, "comments.xml"));
            if (needsExtendedComments) {
                opc.addOverride(DocxConstants.COMMENTS_EXTENDED_PART, DocxConstants.COMMENTS_EXTENDED_CONTENT_TYPE);
                opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship("rId" + next[0]++, DocxConstants.COMMENTS_EXTENDED_RELATIONSHIP, "commentsExtended.xml"));
            }
        }

        // numbering.xml is written after document.xml and the headers/footers because only then is it clear how
        // many numbered lists need their own numbering.
        Map<Block, XElement> preservedBlocks = computePreservedBlocks(document, sourceDocument.body(), opc, next, sourceNumbering != null,
                sourceStylesPreserved(document), context.preservedNoteIds());
        opc.writeXmlPart(DocxConstants.DOCUMENT_PART, writer -> writeDocument(writer, document, context, headerFooters, preservedBlocks, options.progress()));

        for (Map.Entry<BandKey, HeaderFooterResource> entry : headerFooters.entrySet()) {
            int sectionIndex = entry.getKey().sectionIndex();
            DocxBand band = entry.getKey().band();
            HeaderFooterResource resource = entry.getValue();
            Section section = document.sections().get(sectionIndex);
            boolean isHeader = band == DocxBand.HEADER || band == DocxBand.HEADER_FIRST || band == DocxBand.HEADER_EVEN;
            Map<Block, XElement> preservedBandBlocks = computePreservedBandBlocks(
                    document, sourceBands, sectionIndex, band, resource, opc, sourceNumbering != null, sourceStylesPreserved(document));
            opc.writeXmlPart(resource.partName(), writer -> writeHeaderFooter(writer, resource.content(), isHeader, contentWidthTwips(section),
                    resource.imageRelationships(), resource.hyperlinkRelationships(), context, preservedBandBlocks));
        }

        if (context.hasFootnotes()) {
            opc.writeXmlPart(DocxConstants.FOOTNOTES_PART, writer -> writeNotes(writer, context.footnotes(), false, context, footnoteLinks));
        }

        if (context.hasEndnotes()) {
            opc.writeXmlPart(DocxConstants.ENDNOTES_PART, writer -> writeNotes(writer, context.endnotes(), true, context, endnoteLinks));
        }

        if (!commentInfo.body().isEmpty()) {
            opc.writeXmlPart(DocxConstants.COMMENTS_PART, writer -> DocxComments.writeCommentsPart(writer, context, commentInfo.body()));
            if (needsExtendedComments) {
                opc.writeXmlPart(DocxConstants.COMMENTS_EXTENDED_PART, writer -> DocxComments.writeExtendedPart(writer, context, commentInfo.body()));
            }
        }

        writeStylesPart(opc, document, xmlBehavior, document.sourcePackage());
        writeNumberingPart(opc, context.usedNumbering(), firstAbstractNumId, sourceNumbering != null ? sourceNumbering.root() : null);
        opc.writeXmlPart(DocxConstants.CORE_PROPERTIES_PART, writer -> writeCoreProperties(writer, document.metadata(), xmlBehavior));
        opc.writeXmlPart(DocxConstants.APP_PROPERTIES_PART, DocxPackageBuilder::writeAppProperties);
        if (customProperties != null && !customProperties.isEmpty()) {
            opc.writeXmlPart(DocxConstants.CUSTOM_PROPERTIES_PART, writer -> writeCustomProperties(writer, customProperties, xmlBehavior));
        }
        List<CustomXmlPart> customXmlParts = document.metadata().customXmlParts();
        if (customXmlParts != null && !customXmlParts.isEmpty()) {
            writeCustomXmlParts(opc, customXmlParts, next);
        }
        MacroProject macroProject = document.metadata().macroProject();
        if (macroProject != null) {
            opc.addBinaryPart(DocxConstants.VBA_PROJECT_PART, macroProject.data());
            opc.addOverride("/" + DocxConstants.VBA_PROJECT_PART, DocxConstants.VBA_PROJECT_CONTENT_TYPE);
            opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship("rId" + next[0]++, DocxConstants.VBA_PROJECT_RELATIONSHIP, "vbaProject.bin"));
        }
        FontCollection embeddedFonts = options.embeddedFonts();
        boolean fontsEmbedded = embeddedFonts != null && DocxFontEmbedding.embed(opc, document, embeddedFonts, next, handler);
        opc.writeXmlPart(DocxConstants.SETTINGS_PART, writer -> writeSettings(writer, evenAndOddHeaders, options.protection(), options.protectionPassword(),
                document.metadata().variables(), xmlBehavior, document.sourcePackage(), options.autoHyphenation(), options.hyphenationZone(), fontsEmbedded,
                document.defaults().addParagraphSpacing()));

        // AF05: carry over source package parts the builder does not generate so they survive a read→write round trip.
        preserveSourceParts(opc, document, next, handler);
    }

    /** Opens a source package; null when it is not a ZIP. */
    static ZipReader openZip(byte[] bytes) {
        try {
            return new ZipReader(bytes);
        } catch (IOException e) {
            return null;
        }
    }

    private static void preserveSourceParts(OpcPackageWriter opc, PortableDocument document, int[] next, UnsupportedFeatureHandler handler) {
        byte[] sourcePackage = document.sourcePackage();
        if (sourcePackage == null || sourcePackage.length == 0) {
            return;
        }

        ZipReader source = zipOrThrow(sourcePackage);

        // Only a DOCX source may be reused: the parts of an ODT would carry its whole original text along.
        if (source.entry(DocxConstants.DOCUMENT_PART) == null) {
            return;
        }

        SourceContentTypes contentTypes = SourceContentTypes.read(source);
        Set<String> reachable = reachableModelParts(opc, source);
        boolean commentsModelled = !modelledCommentIds(sourcePackage).isEmpty();
        Set<String> embeddingTargets = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (SourceRelationship r : readSourceRelationships(source, DocxConstants.DOCUMENT_PART).values()) {
            if (r.type().equals(DocxEmbeddedObjects.OLE_OBJECT_RELATIONSHIP) || r.type().equals(DocxEmbeddedObjects.PACKAGE_RELATIONSHIP)) {
                embeddingTargets.add("word/" + r.target());
            }
        }
        boolean modelWritesComments = opc.hasWritten(DocxConstants.COMMENTS_PART);

        for (ZipReader.Entry entry : source.entries()) {
            String name = entry.fullName();
            if (name.isEmpty() || name.endsWith("/") || opc.hasWritten(name) || opc.isReserved(name)) {
                continue;
            }

            // Word's [trash] folder holds the leftovers of deleted parts: no content type, nothing points to them, and
            // they may hold removed content.
            if (startsWithIgnoreCase(name, "[trash]/")) {
                continue;
            }

            // Headers, notes, media and charts come from the model; a source copy nothing points to any more
            // would keep removed content in the package.
            String owner = modelPartOwner(name);
            if (owner != null && !reachable.contains(owner)) {
                continue;
            }

            // The comments part is generated from the model (ADR-0026); a stale copy would keep deleted comments.
            if (commentsModelled && isCommentsPart(name)) {
                continue;
            }

            // The embedding parts of the document part are written from the model (ADR-0029).
            if (embeddingTargets.contains(name)) {
                continue;
            }

            // The VBA project is written from the model (ADR-0028).
            if (name.equalsIgnoreCase(DocxConstants.VBA_PROJECT_PART) || name.equalsIgnoreCase("word/vbaData.xml")) {
                continue;
            }

            // A signature does not cover a changed document.
            if (startsWithIgnoreCase(name, DocxSignatureWriter.FOLDER)) {
                handler.report("DOCX: the signature of the source document is removed; it does not cover the changed document.");
                continue;
            }

            opc.addBinaryPart(name, readEntry(entry));
            contentTypes.register(opc, name);
        }

        // Anchors the reader could not map still point at the source comments part; keep it reachable.
        if (!commentsModelled && !modelWritesComments) {
            for (SourceRelationship relationship : readSourceRelationships(source, DocxConstants.DOCUMENT_PART).values()) {
                if (relationship.type().toLowerCase(Locale.ROOT).contains("comments")) {
                    opc.addRelationship(DocxConstants.DOCUMENT_PART,
                            new OpcRelationship("rId" + next[0]++, relationship.type(), relationship.target(), relationship.targetMode()));
                }
            }
        }
    }

    /** {@code string.TrimStart(c)}. */
    static String trimStart(String text, char c) {
        int start = 0;
        while (start < text.length() && text.charAt(start) == c) {
            start++;
        }
        return text.substring(start);
    }

    /** {@code Path.GetExtension(name).TrimStart('.')}: the text after the last dot of the last segment, or "". */
    static String extensionOf(String name) {
        int slash = name.lastIndexOf('/');
        int dot = name.lastIndexOf('.');
        return dot > slash && dot < name.length() - 1 ? name.substring(dot + 1) : "";
    }

    /**
     * Resolves a relationship target against its source part as {@code new Uri("http://package.local/" + part, target)}
     * does; null for a target with a scheme, a query or a fragment (it leaves the package).
     */
    static String resolveSourceTarget(String sourcePart, String target) {
        int colon = target.indexOf(':');
        int slash = target.indexOf('/');
        if ((colon >= 0 && (slash < 0 || colon < slash)) || target.indexOf('?') >= 0 || target.indexOf('#') >= 0 || target.startsWith("//")) {
            return null;
        }
        return OpcPackageWriter.resolveTarget(sourcePart, target);
    }

    static boolean startsWithIgnoreCase(String text, String prefix) {
        return text.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    static boolean endsWithIgnoreCase(String text, String suffix) {
        return text.length() >= suffix.length() && text.regionMatches(true, text.length() - suffix.length(), suffix, 0, suffix.length());
    }

    /** Opens a source package the caller expects to be a ZIP; a broken one fails unchecked, as .NET's InvalidDataException. */
    static ZipReader zipOrThrow(byte[] bytes) {
        try {
            return new ZipReader(bytes);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Reads a whole entry; an I/O error of the in-memory archive fails unchecked. */
    static byte[] readEntry(ZipReader.Entry entry) {
        try {
            return TemplatePackage.readEntry(entry);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /**
     * The ids of the source comments the reader maps into the model (ADR-0026); their anchors and their part are
     * written from the model, not carried over.
     */
    static Set<String> modelledCommentIds(byte[] sourcePackage) {
        Set<String> ids = new HashSet<>();
        try {
            ZipReader archive = new ZipReader(sourcePackage);
            ZipReader.Entry entry = archive.entry(DocxConstants.COMMENTS_PART);
            if (entry == null) {
                return ids;
            }

            for (XElement comment : ReaderGuard.loadXml(TemplatePackage.readEntry(entry)).descendants(w("comment"))) {
                String id = comment.attributeValue(w("id"));
                if (id != null) {
                    Integer value = NetFormat.tryParseInt(id);
                    if (value != null && value >= 0) {
                        ids.add(id);
                    }
                }
            }
        } catch (IOException | XmlException exception) {
            // As in .NET: a broken comments part maps nothing.
        }
        return ids;
    }

    private static final Pattern MODEL_PART_PATTERN = Pattern.compile(
            "^word/(?:(?:header|footer)\\d*\\.xml|footnotes\\.xml|endnotes\\.xml|media/.+|charts/.+)$",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    /**
     * The part a source part belongs to when the model generates parts of its kind (header, footer, notes, media,
     * chart, or the relationships part of one), else null.
     */
    private static String modelPartOwner(String name) {
        String owner = name;
        int rels = name.lastIndexOf("_rels/");
        if (rels >= 0 && name.endsWith(".rels")) {
            owner = name.substring(0, rels) + name.substring(rels + "_rels/".length(), name.length() - ".rels".length());
        }
        return MODEL_PART_PATTERN.matcher(owner).matches() ? owner : null;
    }

    /** The source parts of the model kinds that the written package still points to. */
    private static Set<String> reachableModelParts(OpcPackageWriter opc, ZipReader source) {
        Set<String> reachable = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        Deque<String> pending = new ArrayDeque<>();
        for (String target : opc.internalTargets()) {
            pending.push(target);
        }
        while (!pending.isEmpty()) {
            String part = pending.pop();
            // A part the writer generated has its own new relationships; only a copied source part keeps the source ones.
            if (!reachable.add(part) || opc.hasWritten(part)) {
                continue;
            }

            for (SourceRelationship relationship : readSourceRelationships(source, part).values()) {
                if (!"External".equals(relationship.targetMode())) {
                    pending.push(OpcPackageWriter.resolveTarget(part, relationship.target()));
                }
            }
        }
        return reachable;
    }

    private static boolean isCommentsPart(String name) {
        return startsWithIgnoreCase(name, "word/comments") && endsWithIgnoreCase(name, ".xml");
    }

    /** The content types of the source package, re-registered for preserved parts. */
    private static final class SourceContentTypes {
        private final Map<String, String> overrides = new HashMap<>();
        private final Map<String, String> defaults = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        static SourceContentTypes read(ZipReader source) {
            SourceContentTypes result = new SourceContentTypes();
            ZipReader.Entry entry = source.entry("[Content_Types].xml");
            if (entry == null) {
                return result;
            }

            XDocument xml = ReaderGuard.loadXml(readEntry(entry));
            List<XElement> elements = xml.root() != null ? xml.root().elements() : List.of();
            for (XElement element : elements) {
                String partName = element.attributeValue(XName.of("PartName"));
                String extension = element.attributeValue(XName.of("Extension"));
                String contentType = element.attributeValue(XName.of("ContentType"));
                if (contentType == null) {
                    continue;
                }

                switch (element.name().localName()) {
                    case "Override" -> {
                        if (partName != null) {
                            result.overrides.put(trimStart(partName, '/'), contentType);
                        }
                    }
                    case "Default" -> {
                        if (extension != null) {
                            result.defaults.put(extension, contentType);
                        }
                    }
                    default -> { }
                }
            }
            return result;
        }

        void register(OpcPackageWriter opc, String partName) {
            String contentType = overrides.get(partName);
            if (contentType != null) {
                opc.addOverride("/" + partName, contentType);
                return;
            }

            String extension = extensionOf(partName);
            if (!extension.isEmpty()) {
                String defaultContentType = defaults.get(extension);
                if (defaultContentType != null) {
                    opc.addDefault(extension, defaultContentType);
                }
            }
        }
    }

    /**
     * Writes {@code styles.xml}. If the model neither adds named styles nor changes the document defaults, the source
     * styles part is adopted (AF08) and only the generated styles that are missing by {@code w:styleId} are merged in.
     */
    private static void writeStylesPart(OpcPackageWriter opc, PortableDocument document, InvalidXmlCharacterBehavior xmlBehavior, byte[] sourcePackage) {
        // The source definitions stay only when the model did not change any of them.
        if ((document.styles().isEmpty() || NamedStyleComparer.unchanged(document.styles(), document.sourceStyles()))
                && NamedStyleComparer.characterStylesUnchanged(document.characterStyles(), document.sourceCharacterStyles())
                && Objects.equals(document.defaults(), document.sourceDefaults())) {
            XElement sourceStyles = readSourceStyles(sourcePackage);
            if (sourceStyles != null) {
                mergeStyles(sourceStyles, renderStyles(document, xmlBehavior));
                opc.writeXmlPart(DocxConstants.STYLES_PART, sourceStyles::writeTo);
                return;
            }
        }

        opc.writeXmlPart(DocxConstants.STYLES_PART, writer -> writeStyles(
                writer, document.defaults(), document.metadata().language(), xmlBehavior,
                TableScan.collectStyles(document), document.styles(), document.characterStyles()));
    }

    static XElement renderStyles(PortableDocument document, InvalidXmlCharacterBehavior xmlBehavior) {
        return render(writer -> writeStyles(
                writer, document.defaults(), document.metadata().language(), xmlBehavior,
                TableScan.collectStyles(document), document.styles(), document.characterStyles()));
    }

    /** Writes with an XmlWriter into a string and parses it as {@code XElement.Parse} does (whitespace dropped). */
    static XElement render(Consumer<XmlWriter> write) {
        StringWriter builder = new StringWriter();
        try (XmlWriter writer = new XmlWriter(builder, true)) {
            write.accept(writer);
        }
        return XElement.parse(builder.toString());
    }

    private static XElement readSourceStyles(byte[] sourcePackage) {
        return readSourceRoot(sourcePackage, DocxConstants.STYLES_PART);
    }

    /** The root of a part of the source package; null when there is no source or no such part. */
    private static XElement readSourceRoot(byte[] sourcePackage, String part) {
        if (sourcePackage == null || sourcePackage.length == 0) {
            return null;
        }

        ZipReader source = zipOrThrow(sourcePackage);
        ZipReader.Entry entry = source.entry(part);
        return entry != null ? ReaderGuard.loadXml(readEntry(entry)).root() : null;
    }

    private static void mergeStyles(XElement target, XElement generated) {
        Set<String> existing = new HashSet<>();
        for (XElement element : target.elements(w("style"))) {
            String id = element.attributeValue(w("styleId"));
            if (id != null) {
                existing.add(id);
            }
        }

        for (XElement style : new ArrayList<>(generated.elements(w("style")))) {
            String id = style.attributeValue(w("styleId"));
            if (id != null && existing.add(id)) {
                style.remove();
                target.add(style);
            }
        }
    }

    /**
     * AF06: computes the source body elements that may be re-emitted verbatim for a changed body — top-level blocks
     * that are still the exact instances the reader produced (reference equality) and whose XML references nothing the
     * writer regenerates.
     */
    private static Map<Block, XElement> computePreservedBlocks(
            PortableDocument document, XElement sourceBody, OpcPackageWriter opc, int[] next,
            boolean numberingPreserved, boolean stylesPreserved, Set<NoteId> preservedNoteIds) {
        byte[] bytes = document.sourcePackage();
        List<Section> sourceSections = document.sourceSections();
        if (bytes == null || bytes.length == 0 || sourceSections == null || sourceSections.isEmpty() || sourceBody == null) {
            return null;
        }

        Set<String> modelledComments = modelledCommentIds(bytes);

        // Flatten across sections; section-break paragraphs and the body-level sectPr are structural.
        List<Block> sourceBlocks = new ArrayList<>();
        for (Section section : sourceSections) {
            sourceBlocks.addAll(section.blocks());
        }
        List<Block> currentBlocks = new ArrayList<>();
        for (Section section : document.sections()) {
            currentBlocks.addAll(section.blocks());
        }
        if (sourceBlocks.isEmpty()) {
            return null;
        }

        Map<String, SourceRelationship> sourceRelationships = new HashMap<>();
        try {
            ZipReader archive = new ZipReader(bytes);
            ZipReader.Entry relsEntry = archive.entry(OpcPackageWriter.relsPartName(DocxConstants.DOCUMENT_PART));
            if (relsEntry != null) {
                sourceRelationships = readSourceRelationships(ReaderGuard.loadXml(TemplatePackage.readEntry(relsEntry)));
            }
        } catch (IOException | XmlException exception) {
            return null;
        }

        List<XElement> elements = new ArrayList<>();
        for (XElement element : sourceBody.elements()) {
            if ((element.name().equals(w("p")) || element.name().equals(w("tbl"))) && sectPrOf(element) == null) {
                elements.add(element);
            }
        }
        return matchPreserved(sourceBlocks, currentBlocks, elements, opc, DocxConstants.DOCUMENT_PART, sourceRelationships, next,
                numberingPreserved, stylesPreserved, modelledComments, preservedNoteIds);
    }

    private static XElement sectPrOf(XElement paragraph) {
        XElement pPr = paragraph.element(w("pPr"));
        return pPr != null ? pPr.element(w("sectPr")) : null;
    }

    private static Map<Block, XElement> matchPreserved(
            List<Block> sourceBlocks, List<Block> currentBlocks, List<XElement> elements, OpcPackageWriter opc, String part,
            Map<String, SourceRelationship> sourceRelationships, int[] next, boolean numberingPreserved, boolean stylesPreserved,
            Set<String> modelledComments, Set<NoteId> preservedNoteIds) {
        if (elements.size() != sourceBlocks.size()) {
            return null;
        }

        Map<Block, Integer> sourceIndex = new IdentityHashMap<>();
        for (int index = 0; index < sourceBlocks.size(); index++) {
            if (sourceIndex.putIfAbsent(sourceBlocks.get(index), index) != null) {
                sourceIndex.put(sourceBlocks.get(index), -1);
            }
        }

        Map<Block, XElement> result = new IdentityHashMap<>();
        Set<Block> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Block block : currentBlocks) {
            if (!seen.add(block)) {
                continue;
            }
            Integer index = sourceIndex.get(block);
            if (index == null || index < 0
                    || !isSelfContained(elements.get(index), numberingPreserved, stylesPreserved, modelledComments, preservedNoteIds)
                    || !tryPreserveRelationships(elements.get(index), opc, part, sourceRelationships, next)) {
                continue;
            }
            result.put(block, elements.get(index));
        }
        return result.isEmpty() ? null : result;
    }

    /** A note id of the notes part: endnote or footnote, and its number. */
    record NoteId(boolean endnote, int id) {}

    /**
     * Whether a source block's XML references only things that survive the rewrite: relationship ids (images,
     * hyperlinks) never do. Style references are safe when the source styles are adopted (AF08); numbering references
     * are safe when the source numbering is preserved.
     */
    private static boolean isSelfContained(XElement element, boolean numberingPreserved, boolean stylesPreserved,
            Set<String> modelledComments, Set<NoteId> preservedNoteIds) {
        for (XElement node : element.descendantsAndSelf()) {
            XName name = node.name();
            if (name.equals(w("pStyle")) || name.equals(w("rStyle")) || name.equals(w("tblStyle"))) {
                if (!stylesPreserved) {
                    return false;
                }
            }

            if (!numberingPreserved && name.equals(w("numPr"))) {
                return false;
            }

            // Comments are modelled (ADR-0026); an anchor whose comment the reader could not map stays preserved XML.
            if (name.equals(w("commentRangeStart")) || name.equals(w("commentRangeEnd")) || name.equals(w("commentReference"))) {
                String commentId = node.attributeValue(w("id"));
                if (commentId != null && modelledComments.contains(commentId)) {
                    return false;
                }
            }

            // Tracked changes of the text are modelled (ADR-0027); a change of the paragraph mark stays preserved.
            if ((name.equals(w("ins")) || name.equals(w("del")) || name.equals(w("moveFrom")) || name.equals(w("moveTo")))
                    && (node.parent() == null || !node.parent().name().equals(w("rPr")))) {
                return false;
            }

            // A note reference keeps its source id only when the writer could preserve that id.
            if (name.equals(w("footnoteReference")) || name.equals(w("endnoteReference"))) {
                boolean endnote = name.equals(w("endnoteReference"));
                Integer noteId = NetFormat.tryParseInt(node.attributeValue(w("id")));
                if (preservedNoteIds == null || noteId == null || !preservedNoteIds.contains(new NoteId(endnote, noteId))) {
                    return false;
                }
            }

            // A bookmark range that crosses the block boundary loses its other half here (OF-C03).
            if (name.equals(w("bookmarkStart")) || name.equals(w("bookmarkEnd"))) {
                String bookmarkId = node.attributeValue(w("id"));
                if (bookmarkId != null && !siblingBookmarkIds(element).contains(bookmarkId)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The ids of the bookmark starts and ends inside one block. */
    private static Set<String> siblingBookmarkIds(XElement element) {
        Set<String> ids = new HashSet<>();
        for (XElement node : element.descendants()) {
            if (node.name().equals(w("bookmarkStart")) || node.name().equals(w("bookmarkEnd"))) {
                String id = node.attributeValue(w("id"));
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    private record SourceDocumentInfo(XElement body, int maxDrawingId, int maxBookmarkId) {}

    private static SourceDocumentInfo readSourceDocument(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return new SourceDocumentInfo(null, 0, 0);
        }

        try {
            ZipReader archive = new ZipReader(bytes);
            ZipReader.Entry entry = archive.entry(DocxConstants.DOCUMENT_PART);
            if (entry == null) {
                return new SourceDocumentInfo(null, 0, 0);
            }

            XDocument document = ReaderGuard.loadXml(TemplatePackage.readEntry(entry));
            XElement body = document.root() != null ? document.root().element(w("body")) : null;
            return new SourceDocumentInfo(body, body == null ? 0 : maxDrawingId(body), body == null ? 0 : maxBookmarkId(body));
        } catch (IOException | XmlException exception) {
            return new SourceDocumentInfo(null, 0, 0);
        }
    }

    /** A header/footer part of the source package with the relationships of that part (OF-B08). */
    private record SourceBand(String partName, XElement root, Map<String, SourceRelationship> relationships, int maxDrawingId, int maxBookmarkId) {}

    private record BandReferenceKind(String reference, String type, boolean isHeader, DocxBand band) {}

    /** The band references of a {@code w:sectPr}, in the order the reader reads them. */
    private static final BandReferenceKind[] BAND_REFERENCES = {
        new BandReferenceKind("headerReference", "default", true, DocxBand.HEADER),
        new BandReferenceKind("footerReference", "default", false, DocxBand.FOOTER),
        new BandReferenceKind("headerReference", "first", true, DocxBand.HEADER_FIRST),
        new BandReferenceKind("footerReference", "first", false, DocxBand.FOOTER_FIRST),
        new BandReferenceKind("headerReference", "even", true, DocxBand.HEADER_EVEN),
        new BandReferenceKind("footerReference", "even", false, DocxBand.FOOTER_EVEN),
    };

    /**
     * Reads the band parts the sections of the source package reference, keyed by section index and band kind. When
     * the section count no longer matches the model, band preservation is skipped entirely.
     */
    private static Map<BandKey, SourceBand> readSourceBands(PortableDocument document, XElement sourceBody) {
        Map<BandKey, SourceBand> result = new HashMap<>();
        byte[] bytes = document.sourcePackage();
        List<Section> sourceSections = document.sourceSections();
        if (bytes == null || bytes.length == 0 || sourceSections == null || sourceSections.isEmpty() || sourceBody == null) {
            return result;
        }

        List<XElement> sectionProperties = new ArrayList<>();
        for (XElement element : sourceBody.elements()) {
            XElement sectPr = element.name().equals(w("sectPr")) ? element : sectPrOf(element);
            if (sectPr != null) {
                sectionProperties.add(sectPr);
            }
        }
        if (sectionProperties.size() != sourceSections.size()) {
            return result;
        }

        try {
            ZipReader archive = new ZipReader(bytes);
            Map<String, String> targets = readSourceRelationshipTargets(archive, DocxConstants.DOCUMENT_PART);
            for (int sectionIndex = 0; sectionIndex < sectionProperties.size(); sectionIndex++) {
                for (BandReferenceKind kind : BAND_REFERENCES) {
                    String relationshipId = bandReference(sectionProperties.get(sectionIndex), kind.reference(), kind.type());
                    String partName = relationshipId != null ? targets.get(relationshipId) : null;
                    XElement root = partName != null ? readSourcePart(archive, partName) : null;
                    if (root == null || !root.name().equals(w(kind.isHeader() ? "hdr" : "ftr"))) {
                        continue;
                    }

                    result.put(new BandKey(sectionIndex, kind.band()), new SourceBand(
                            partName, root, readSourceRelationships(archive, partName), maxDrawingId(root), maxBookmarkId(root)));
                }
            }
        } catch (IOException | XmlException | IllegalArgumentException exception) {
            result.clear();
        }
        return result;
    }

    /** OF-B08: the blocks of one band that may be re-emitted as their source XML. */
    private static Map<Block, XElement> computePreservedBandBlocks(
            PortableDocument document, Map<BandKey, SourceBand> sourceBands, int sectionIndex, DocxBand band,
            HeaderFooterResource resource, OpcPackageWriter opc, boolean numberingPreserved, boolean stylesPreserved) {
        SourceBand source = sourceBands.get(new BandKey(sectionIndex, band));
        List<Section> sourceSections = document.sourceSections();
        if (source == null || sourceSections == null || sectionIndex >= sourceSections.size()) {
            return null;
        }
        HeaderFooter sourceBand = sourceBandOf(sourceSections.get(sectionIndex), band);
        if (sourceBand == null || sourceBand.blocks().isEmpty()) {
            return null;
        }

        List<XElement> elements = new ArrayList<>();
        for (XElement element : source.root().elements()) {
            if (element.name().equals(w("p")) || element.name().equals(w("tbl"))) {
                elements.add(element);
            }
        }
        int[] next = { resource.nextRelationshipIndex() };
        Set<String> modelled = document.sourcePackage() != null ? modelledCommentIds(document.sourcePackage()) : new HashSet<>();
        return matchPreserved(sourceBand.blocks(), resource.content().blocks(), elements, opc, resource.partName(), source.relationships(),
                next, numberingPreserved, stylesPreserved, modelled, null);
    }

    /** The band of a source section for one band kind. */
    private static HeaderFooter sourceBandOf(Section section, DocxBand band) {
        return switch (band) {
            case HEADER -> section.header();
            case FOOTER -> section.footer();
            case HEADER_FIRST -> section.firstHeader();
            case FOOTER_FIRST -> section.firstFooter();
            case HEADER_EVEN -> section.evenHeader();
            case FOOTER_EVEN -> section.evenFooter();
        };
    }

    private static int bandMaxDrawingId(Collection<SourceBand> bands) {
        int max = 0;
        for (SourceBand band : bands) {
            max = Math.max(max, band.maxDrawingId());
        }
        return max;
    }

    private static int bandMaxBookmarkId(Collection<SourceBand> bands) {
        int max = 0;
        for (SourceBand band : bands) {
            max = Math.max(max, band.maxBookmarkId());
        }
        return max;
    }

    /** The relationship id of a band reference of a section property element. */
    private static String bandReference(XElement sectPr, String elementName, String type) {
        for (XElement reference : sectPr.elements(w(elementName))) {
            String referenceType = reference.attributeValue(w("type"));
            if ((referenceType != null ? referenceType : "default").equals(type)) {
                return reference.attributeValue(RNS.name("id"));
            }
        }
        return null;
    }

    /** The internal targets of the relationships of a part, resolved to package part names. */
    private static Map<String, String> readSourceRelationshipTargets(ZipReader archive, String sourcePart) {
        Map<String, String> result = new HashMap<>();
        XDocument relationships = readSourcePartDocument(archive, OpcPackageWriter.relsPartName(sourcePart));
        if (relationships == null || relationships.root() == null) {
            return result;
        }

        for (XElement relationship : relationships.root().elements()) {
            String id = relationship.attributeValue(XName.of("Id"));
            String target = relationship.attributeValue(XName.of("Target"));
            if (id == null || target == null || "External".equals(relationship.attributeValue(XName.of("TargetMode")))) {
                continue;
            }

            String resolved = resolveSourceTarget(sourcePart, target);
            if (resolved != null) {
                result.put(id, resolved);
            }
        }
        return result;
    }

    /** The relationships of a source part, keyed by their id. */
    private static Map<String, SourceRelationship> readSourceRelationships(ZipReader archive, String sourcePart) {
        XDocument relationships = readSourcePartDocument(archive, OpcPackageWriter.relsPartName(sourcePart));
        return relationships != null ? readSourceRelationships(relationships) : new LinkedHashMap<>();
    }

    private static XDocument readSourcePartDocument(ZipReader archive, String partName) {
        ZipReader.Entry entry = archive.entry(partName);
        if (entry == null) {
            return null;
        }

        try {
            return ReaderGuard.loadXml(TemplatePackage.readEntry(entry));
        } catch (IOException | XmlException exception) {
            return null;
        }
    }

    /** Reads the root element of a package part; null when it is missing or malformed. */
    private static XElement readSourcePart(ZipReader archive, String partName) {
        XDocument document = readSourcePartDocument(archive, partName);
        return document != null ? document.root() : null;
    }

    private static int maxDrawingId(XElement root) {
        int max = 0;
        for (XElement docPr : root.descendants(XNamespace.get(DocxConstants.DRAWING_WORDPROCESSING_NAMESPACE).name("docPr"))) {
            Integer id = NetFormat.tryParseInt(docPr.attributeValue(XName.of("id")));
            max = Math.max(max, id != null ? id : 0);
        }
        return max;
    }

    private static int maxBookmarkId(XElement root) {
        int max = 0;
        List<XElement> all = new ArrayList<>(root.descendants(w("bookmarkStart")));
        all.addAll(root.descendants(w("bookmarkEnd")));
        for (XElement bookmark : all) {
            Integer id = NetFormat.tryParseInt(bookmark.attributeValue(w("id")));
            max = Math.max(max, id != null ? id : 0);
        }
        return max;
    }

    static int nextId(int max, String what) {
        if (max == Integer.MAX_VALUE) {
            throw new DocumentValidationException("DOCX: the source " + what + " space is exhausted.");
        }
        return max + 1;
    }

    private static Map<String, SourceRelationship> readSourceRelationships(XDocument relationships) {
        Map<String, SourceRelationship> result = new LinkedHashMap<>();
        List<XElement> elements = relationships.root() != null ? relationships.root().elements() : List.of();
        for (XElement relationship : elements) {
            String id = relationship.attributeValue(XName.of("Id"));
            String type = relationship.attributeValue(XName.of("Type"));
            String target = relationship.attributeValue(XName.of("Target"));
            String targetMode = relationship.attributeValue(XName.of("TargetMode"));
            if (id != null && type != null && target != null) {
                result.put(id, new SourceRelationship(type, target, targetMode));
            }
        }
        return result;
    }

    /**
     * Preserves the source relationships a kept block references: each {@code r:*} id is copied as a fresh
     * relationship with a new id and rewritten in the element. Returns false when a referenced relationship is missing.
     */
    private static boolean tryPreserveRelationships(XElement element, OpcPackageWriter opc, String sourcePart,
            Map<String, SourceRelationship> sourceRelationships, int[] next) {
        List<XAttribute> attributes = new ArrayList<>();
        for (XElement node : element.descendantsAndSelf()) {
            attributes.addAll(node.attributes());
        }
        for (XAttribute attribute : attributes) {
            if (!attribute.name().namespace().equals(RNS)) {
                continue;
            }

            SourceRelationship relationship = sourceRelationships.get(attribute.value());
            if (relationship == null) {
                return false;
            }

            String relationshipId = "rId" + next[0]++;
            opc.addRelationship(sourcePart, new OpcRelationship(relationshipId, relationship.type(), relationship.target(), relationship.targetMode()));
            attribute.setValue(relationshipId);
        }
        return true;
    }

    record SourceRelationship(String type, String target, String targetMode) {}

    private static boolean sourceStylesPreserved(PortableDocument document) {
        return (document.styles().isEmpty() || NamedStyleComparer.unchanged(document.styles(), document.sourceStyles()))
                && NamedStyleComparer.characterStylesUnchanged(document.characterStyles(), document.sourceCharacterStyles())
                && Objects.equals(document.defaults(), document.sourceDefaults())
                && readSourceStyles(document.sourcePackage()) != null;
    }

    private static void writeSettings(XmlWriter writer, boolean evenAndOddHeaders, DocxProtection protection, String password,
            Map<String, String> variables, InvalidXmlCharacterBehavior xmlBehavior, byte[] sourcePackage,
            boolean autoHyphenation, Length hyphenationZone, boolean embedFonts, boolean addParagraphSpacing) {
        XElement settings = readSourceRoot(sourcePackage, DocxConstants.SETTINGS_PART);
        if (settings != null) {
            mergeSettings(settings, evenAndOddHeaders, protection, password, variables, xmlBehavior, autoHyphenation, hyphenationZone, addParagraphSpacing);
            settings.writeTo(writer);
            return;
        }

        writer.writeStartElement("w", "settings", W);
        if (embedFonts) {
            // In CT_Settings w:embedTrueTypeFonts comes before w:documentProtection.
            writer.writeStartElement("w", "embedTrueTypeFonts", W);
            writer.writeEndElement();
        }

        if (protection != DocxProtection.NONE && protection != DocxProtection.REMOVE) {
            writer.writeStartElement("w", "documentProtection", W);
            writeWAttribute(writer, "edit", protectionValue(protection));
            writeWAttribute(writer, "enforcement", "1");
            if (password != null) {
                // ISO/IEC 29500-1, 17.15.1.29: salted hash with an iteration count.
                DocxPasswordHash.Result hash = DocxPasswordHash.compute(password, DocxPasswordHash.createSalt());
                writeWAttribute(writer, "algorithmName", DocxPasswordHash.ALGORITHM_NAME);
                writeWAttribute(writer, "hashValue", hash.hashValue());
                writeWAttribute(writer, "saltValue", hash.saltValue());
                writeWAttribute(writer, "spinCount", Integer.toString(DocxPasswordHash.SPIN_COUNT));
            }
            writer.writeEndElement();
        }

        // BJ01: the automatic hyphenation of Word. In CT_Settings the elements come before w:evenAndOddHeaders.
        if (autoHyphenation) {
            writer.writeStartElement("w", "autoHyphenation", W);
            writer.writeEndElement();

            writer.writeStartElement("w", "hyphenationZone", W);
            writeWAttribute(writer, "val", twips(hyphenationZone != null ? hyphenationZone : Length.fromInches(0.25)));
            writer.writeEndElement();
        }

        if (evenAndOddHeaders) {
            writer.writeStartElement("w", "evenAndOddHeaders", W);
            writer.writeEndElement();
        }

        writer.writeStartElement("w", "compat", W);
        if (addParagraphSpacing) {
            // The spaces between paragraphs add up; without this Word uses the larger of the two.
            writeEmptyElement(writer, "doNotUseHTMLParagraphAutoSpacing");
        }

        writer.writeStartElement("w", "compatSetting", W);
        writeWAttribute(writer, "name", "compatibilityMode");
        writeWAttribute(writer, "uri", DocxConstants.WORD_COMPATIBILITY_URI);
        writeWAttribute(writer, "val", DocxConstants.COMPATIBILITY_MODE);
        writer.writeEndElement();
        writer.writeEndElement();

        // Document variables (DOCVARIABLE) follow w:compat in CT_Settings.
        XElement docVars = documentVariables(variables, xmlBehavior);
        if (docVars != null) {
            docVars.writeTo(writer);
        }

        writer.writeEndElement();
    }

    /** CT_Settings up to w:compat, in schema order; anything else comes later. */
    private static final List<String> SETTINGS_ORDER = List.of(
            "writeProtection", "view", "zoom", "removePersonalInformation", "removeDateAndTime",
            "doNotDisplayPageBoundaries", "displayBackgroundShape", "printPostScriptOverText",
            "printFractionalCharacterWidth", "printFormsData", "embedTrueTypeFonts", "embedSystemFonts",
            "saveSubsetFonts", "saveFormsData", "mirrorMargins", "alignBordersAndEdges",
            "bordersDoNotSurroundHeader", "bordersDoNotSurroundFooter", "gutterAtTop",
            "hideSpellingErrors", "hideGrammaticalErrors", "activeWritingStyle", "proofState",
            "formsDesign", "attachedTemplate", "linkStyles", "stylePaneFormatFilter",
            "stylePaneSortMethod", "documentType", "mailMerge", "revisionView", "trackRevisions",
            "doNotTrackMoves", "doNotTrackFormatting", "documentProtection", "autoFormatOverride",
            "styleLockTheme", "styleLockQFSet", "defaultTabStop", "autoHyphenation",
            "consecutiveHyphenLimit", "hyphenationZone", "doNotHyphenateCaps", "showEnvelope",
            "summaryLength", "clickAndTypeStyle", "defaultTableStyle", "evenAndOddHeaders",
            "bookFoldRevPrinting", "bookFoldPrinting", "bookFoldPrintingSheets",
            "drawingGridHorizontalSpacing", "drawingGridVerticalSpacing",
            "displayHorizontalDrawingGridEvery", "displayVerticalDrawingGridEvery",
            "doNotUseMarginsForDrawingGridOrigin", "drawingGridHorizontalOrigin",
            "drawingGridVerticalOrigin", "doNotShadeFormData", "noPunctuationKerning",
            "characterSpacingControl", "printTwoOnOne", "strictFirstAndLastChars",
            "noLineBreaksAfter", "noLineBreaksBefore", "savePreviewPicture",
            "doNotValidateAgainstSchema", "saveInvalidXml", "ignoreMixedContent",
            "alwaysShowPlaceholderText", "doNotDemarcateInvalidXml", "saveXmlDataOnly",
            "useXSLTWhenSaving", "saveThroughXslt", "showXMLTags", "alwaysMergeEmptyNamespace",
            "updateFields", "hdrShapeDefaults", "footnotePr", "endnotePr", "compat");

    /** Inserts an element into the settings part at the position that CT_Settings requires. */
    private static void insertSetting(XElement settings, XElement element) {
        int position = SETTINGS_ORDER.indexOf(element.name().localName());
        for (XElement child : settings.elements()) {
            int index = SETTINGS_ORDER.indexOf(child.name().localName());
            if (index < 0 || index > position) {
                child.addBeforeSelf(element);
                return;
            }
        }
        settings.add(element);
    }

    /** The {@code w:docVars} element for the document variables; null when there are none. */
    private static XElement documentVariables(Map<String, String> variables, InvalidXmlCharacterBehavior xmlBehavior) {
        if (variables == null || variables.isEmpty()) {
            return null;
        }

        XElement docVars = new XElement(w("docVars"));
        for (Map.Entry<String, String> entry : new TreeMap<>(variables).entrySet()) {
            docVars.add(new XElement(w("docVar"),
                    new XAttribute(w("name"), XmlText.clean(entry.getKey(), xmlBehavior)),
                    new XAttribute(w("val"), XmlText.clean(entry.getValue(), xmlBehavior))));
        }
        return docVars;
    }

    static void mergeSettings(XElement settings, boolean evenAndOddHeaders, DocxProtection protection, String password,
            Map<String, String> variables, InvalidXmlCharacterBehavior xmlBehavior, boolean autoHyphenation, Length hyphenationZone,
            Boolean addParagraphSpacing) {
        List<XElement> existingProtection = new ArrayList<>(settings.elements(w("documentProtection")));
        if (protection != DocxProtection.NONE) {
            for (XElement element : existingProtection) {
                element.remove();
            }
        }

        if (protection != DocxProtection.NONE && protection != DocxProtection.REMOVE) {
            XElement protectionElement = new XElement(w("documentProtection"),
                    new XAttribute(w("edit"), protectionValue(protection)),
                    new XAttribute(w("enforcement"), "1"));
            if (password != null) {
                // ISO/IEC 29500-1, 17.15.1.29: salted hash with an iteration count.
                DocxPasswordHash.Result hash = DocxPasswordHash.compute(password, DocxPasswordHash.createSalt());
                protectionElement.add(new XAttribute(w("algorithmName"), DocxPasswordHash.ALGORITHM_NAME));
                protectionElement.add(new XAttribute(w("hashValue"), hash.hashValue()));
                protectionElement.add(new XAttribute(w("saltValue"), hash.saltValue()));
                protectionElement.add(new XAttribute(w("spinCount"), Integer.toString(DocxPasswordHash.SPIN_COUNT)));
            }
            insertSetting(settings, protectionElement);
        }

        if (autoHyphenation) {
            // BJ01: the element is placed before the elements that follow it in CT_Settings.
            for (XElement element : new ArrayList<>(settings.elements(w("autoHyphenation")))) {
                element.remove();
            }
            for (XElement element : new ArrayList<>(settings.elements(w("hyphenationZone")))) {
                element.remove();
            }
            insertSetting(settings, new XElement(w("autoHyphenation")));
            insertSetting(settings, new XElement(w("hyphenationZone"),
                    new XAttribute(w("val"), twips(hyphenationZone != null ? hyphenationZone : Length.fromInches(0.25)))));
        }

        if (evenAndOddHeaders && settings.elements(w("evenAndOddHeaders")).isEmpty()) {
            insertSetting(settings, new XElement(w("evenAndOddHeaders")));
        }

        if (settings.elements(w("compat")).isEmpty()) {
            insertSetting(settings, new XElement(w("compat"),
                    new XElement(w("compatSetting"),
                            new XAttribute(w("name"), "compatibilityMode"),
                            new XAttribute(w("uri"), DocxConstants.WORD_COMPATIBILITY_URI),
                            new XAttribute(w("val"), DocxConstants.COMPATIBILITY_MODE))));
        }

        if (addParagraphSpacing != null) {
            setParagraphSpacing(settings.element(w("compat")), addParagraphSpacing);
        }

        // The model's variables replace the source's; without variables in the model the source's stay untouched.
        if (variables != null) {
            for (XElement element : new ArrayList<>(settings.elements(w("docVars")))) {
                element.remove();
            }

            XElement docVars = documentVariables(variables, xmlBehavior);
            if (docVars != null) {
                List<XElement> compat = settings.elements(w("compat"));
                if (!compat.isEmpty()) {
                    compat.get(compat.size() - 1).addAfterSelf(docVars);
                } else {
                    settings.add(docVars);
                }
            }
        }
    }

    /**
     * The CT_Compat elements that come after {@code w:doNotUseHTMLParagraphAutoSpacing} (ISO/IEC 29500-1, 17.15.3): it goes
     * before the first of them.
     */
    private static final Set<String> AFTER_PARAGRAPH_SPACING = Set.of(
            "layoutRawTableWidth", "layoutTableRowsApart", "useWord97LineBreakRules", "doNotBreakWrappedTables",
            "doNotSnapToGridInCell", "selectFldWithFirstOrLastChar", "applyBreakingRules", "doNotWrapTextWithPunct",
            "doNotUseEastAsianBreakRules", "useWord2002TableStyleRules", "growAutofit", "useFELayout", "useNormalStyleForList",
            "doNotUseIndentAsNumberingTabStop", "useAltKinsokuLineBreakRules", "allowSpaceOfSameStyleInTable",
            "doNotSuppressIndentation", "doNotAutofitConstrainedTables", "autofitToFirstFixedWidthCell", "underlineTabInNumList",
            "displayHangulFixedWidth", "splitPgBreakAndParaMark", "doNotVertAlignCellWithSp", "doNotBreakConstrainedForcedTable",
            "doNotVertAlignInTxbx", "useAnsiKerningPairs", "cachedColBalance", "compatSetting");

    /**
     * States in {@code w:compat} whether the spaces between paragraphs add up ({@code w:doNotUseHTMLParagraphAutoSpacing}),
     * leaving a setting that already says so as it is.
     */
    private static void setParagraphSpacing(XElement compat, boolean add) {
        XName name = w("doNotUseHTMLParagraphAutoSpacing");
        List<XElement> settings = List.copyOf(compat.elements(name));
        String value = settings.isEmpty() ? "0" : settings.get(0).attributeValue(w("val"));
        if ((value == null || value.equals("1") || value.equals("true") || value.equals("on")) == add) {
            return;
        }
        settings.forEach(XElement::remove);
        if (add) {
            XElement element = new XElement(name);
            for (XElement child : compat.elements()) {
                if (AFTER_PARAGRAPH_SPACING.contains(child.name().localName())) {
                    child.addBeforeSelf(element);
                    return;
                }
            }
            compat.add(element);
        }
    }

    private static String protectionValue(DocxProtection protection) {
        return switch (protection) {
            case COMMENTS -> "comments";
            case TRACKED_CHANGES -> "trackedChanges";
            case FORMS -> "forms";
            case REMOVE -> throw new IllegalArgumentException("Remove is not a protection mode.");
            default -> "readOnly";
        };
    }

    private static void registerParts(OpcPackageWriter opc, boolean macroEnabled) {
        opc.addOverride(DocxConstants.DOCUMENT_PART, macroEnabled ? DocxConstants.MACRO_ENABLED_DOCUMENT_CONTENT_TYPE : DocxConstants.DOCUMENT_CONTENT_TYPE);
        opc.addOverride(DocxConstants.STYLES_PART, DocxConstants.STYLES_CONTENT_TYPE);
        opc.addOverride(DocxConstants.NUMBERING_PART, DocxConstants.NUMBERING_CONTENT_TYPE);
        opc.addOverride(DocxConstants.SETTINGS_PART, DocxConstants.SETTINGS_CONTENT_TYPE);
        opc.addOverride(DocxConstants.CORE_PROPERTIES_PART, DocxConstants.CORE_PROPERTIES_CONTENT_TYPE);
        opc.addOverride(DocxConstants.APP_PROPERTIES_PART, DocxConstants.APP_PROPERTIES_CONTENT_TYPE);
    }

    private static void registerRelationships(OpcPackageWriter opc) {
        opc.addRelationship("", new OpcRelationship("rId1", DocxConstants.OFFICE_DOCUMENT_RELATIONSHIP, DocxConstants.DOCUMENT_PART));
        opc.addRelationship("", new OpcRelationship("rId2", DocxConstants.CORE_PROPERTIES_RELATIONSHIP, DocxConstants.CORE_PROPERTIES_PART));
        opc.addRelationship("", new OpcRelationship("rId3", DocxConstants.APP_PROPERTIES_RELATIONSHIP, DocxConstants.APP_PROPERTIES_PART));

        opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship("rId1", DocxConstants.STYLES_RELATIONSHIP, "styles.xml"));
        opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship("rId2", DocxConstants.NUMBERING_RELATIONSHIP, "numbering.xml"));
        opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship("rId3", DocxConstants.SETTINGS_RELATIONSHIP, "settings.xml"));
    }

    private static void writeDocument(XmlWriter writer, PortableDocument document, DocxWriteContext context,
            Map<BandKey, HeaderFooterResource> headerFooters, Map<Block, XElement> preservedBlocks, Consumer<WriteProgress> progress) {
        writer.writeStartElement("w", "document", W);
        DocxConstants.writeCompatibilityNamespaces(writer);
        writer.writeStartElement("w", "body", W);

        List<Section> sections = document.sections();
        for (int sectionIndex = 0; sectionIndex < sections.size(); sectionIndex++) {
            Cancellation.check();
            Section section = sections.get(sectionIndex);
            long availableWidth = contentWidthTwips(section);
            if (!section.headerPushesBody()) {
                context.handler.report("DOCX: a header that does not push the body is not supported; Word starts the body below a header taller than the top margin.");
            }

            for (Block block : section.blocks()) {
                // AF06: re-emit an unmodified, self-contained source block verbatim; everything else from the model.
                XElement sourceElement = preservedBlocks != null ? preservedBlocks.get(block) : null;
                if (sourceElement != null) {
                    sourceElement.writeTo(writer);
                } else {
                    writeBlock(writer, block, availableWidth, context);
                }
            }

            if (progress != null) {
                progress.accept(new WriteProgress("section", sectionIndex + 1, sections.size()));
            }

            if (sectionIndex < sections.size() - 1) {
                // The paragraph that carries the section end is as small as Word allows; the PDF sets the same height.
                writer.writeStartElement("w", "p", W);
                writer.writeStartElement("w", "pPr", W);
                writeClosingSpacing(writer);
                writeSectionProperties(writer, section, sectionIndex, headerFooters);
                writer.writeEndElement();
                writer.writeEndElement();
            }
        }

        // A body that ends with a table gets its closing paragraph here; Word would add one in the default formatting.
        Section last = sections.get(sections.size() - 1);
        if (!last.blocks().isEmpty() && !ClosingParagraph.endsWithParagraph(last.blocks(), false)) {
            writer.writeStartElement("w", "p", W);
            writer.writeStartElement("w", "pPr", W);
            writeClosingSpacing(writer);
            writer.writeEndElement();
            writer.writeEndElement();
        }

        writeSectionProperties(writer, last, sections.size() - 1, headerFooters);

        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static long contentWidthTwips(Section section) {
        boolean landscape = section.orientation() == PageOrientation.LANDSCAPE;
        Length width = landscape ? section.pageSize().height() : section.pageSize().width();
        return twips(width) - twips(section.margins().left()) - twips(section.margins().right());
    }

    static void writeBlock(XmlWriter writer, Block block, long availableWidth, DocxWriteContext context) {
        switch (block) {
            case Paragraph paragraph -> writeParagraph(writer, paragraph, context, context.spacing.isCompact(paragraph));
            case Heading heading -> writeParagraph(writer, heading.style(), heading.inlines(), context);
            case ListBlock list -> writeListBlock(writer, list, availableWidth, context);
            case TableBlock table -> writeTableBlock(writer, table, availableWidth, context);
            case TableOfContents toc -> writeTableOfContents(writer, toc, context);
            case TableOfFigures figures -> writeTableOfFigures(writer, figures, context);
            case AlphabeticalIndex index -> writeAlphabeticalIndex(writer, index, context);
            case ImageBlock image -> writeImageBlock(writer, image, context);
            case DrawingShape shape -> writeDrawingShape(writer, shape, availableWidth, context);
            case FormField field -> DocxFormControls.write(writer, field, context);
            case Equation equation -> {
                if (context.bandName == null) {
                    DocxMath.write(writer, equation);
                } else {
                    context.handler.report("DOCX: an equation in a header or footer is not written.");
                }
            }
            case ShapeGroup group -> {
                if (context.bandName == null || group.wrap() != ImageWrap.NONE) {
                    writeShapeGroup(writer, group, availableWidth, context);
                } else {
                    context.handler.report("DOCX: a " + (group.isFigure() ? "diagram" : "positioned area") + " in a header or footer is not written.");
                }
            }
            case Chart chart -> {
                String chartRelationship = context.bandName == null ? context.chartRelationships.get(chart) : null;
                if (chartRelationship != null) {
                    DocxCharts.writeInline(writer, chart, chartRelationship, context.nextDrawingId(), context.xmlBehavior, availableWidth);
                } else {
                    context.handler.report("DOCX: a chart in a header or footer is not written.");
                }
            }
            case EmbeddedObject embedded -> {
                DocxEmbeddedObjects.Parts objectParts = context.bandName == null ? context.objectParts.get(embedded) : null;
                if (objectParts != null) {
                    DocxEmbeddedObjects.write(writer, embedded, objectParts, availableWidth, context.xmlBehavior);
                } else {
                    context.handler.report("DOCX: an embedded object outside the body is not written.");
                }
            }
            case ColumnBreak ignored -> {
                if (context.bandName != null) {
                    context.handler.report("DOCX: column breaks in the " + context.bandName + " are omitted.");
                } else {
                    writeColumnBreak(writer);
                }
            }
            case PageBreak ignored -> {
                if (context.bandName != null) {
                    context.handler.report("DOCX: page breaks in the " + context.bandName + " are omitted.");
                } else {
                    writePageBreak(writer);
                }
            }
            default -> { }
        }
    }

    private static final String WPS = DocxConstants.WORDPROCESSING_SHAPE_NAMESPACE;
    private static final String WPG = DocxConstants.WORDPROCESSING_GROUP_NAMESPACE;
    private static final String A = DocxConstants.DRAWING_MAIN_NAMESPACE;
    private static final String WP = DocxConstants.DRAWING_WORDPROCESSING_NAMESPACE;

    /**
     * A shape or text box (ADR-0022): {@code wps:wsp} in an inline or anchored drawing. Word 2010 and newer read it
     * directly; the text of a text box is written like a body paragraph.
     */
    private static void writeDrawingShape(XmlWriter writer, DrawingShape shape, long availableWidth, DocxWriteContext context) {
        int drawingId = context.nextDrawingId();
        writer.writeStartElement("w", "p", W);
        writer.writeStartElement("w", "r", W);
        writer.writeStartElement("w", "drawing", W);

        writeDrawingStart(writer, shape.wrap(), FloatPlacement.of(shape), shape.width(), shape.height());
        writer.writeStartElement("wp", "docPr", WP);
        writer.writeAttributeString("id", Integer.toString(drawingId));
        writer.writeAttributeString("name", "Shape " + drawingId);
        if (shape.altText() != null && !shape.altText().isEmpty()) {
            writer.writeAttributeString("descr", XmlText.clean(shape.altText(), context.xmlBehavior));
        }
        writer.writeEndElement();

        writer.writeStartElement("a", "graphic", A);
        writer.writeStartElement("a", "graphicData", A);
        writer.writeAttributeString("uri", WPS);
        writeShapeBody(writer, shape, 0, 0, context, 1);
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    /** The start of a {@code wp:inline}, or of a {@code wp:anchor} with its position and wrapping, up to its {@code wp:docPr}. */
    private static void writeDrawingStart(XmlWriter writer, ImageWrap wrap, FloatPlacement placement, Length width, Length height) {
        boolean anchored = wrap != ImageWrap.NONE;
        writer.writeStartElement("wp", anchored ? "anchor" : "inline", WP);
        writeImageDistances(writer);
        if (anchored) {
            writer.writeAttributeString("simplePos", "0");
            writer.writeAttributeString("relativeHeight", "251658240");
            writer.writeAttributeString("behindDoc", wrap == ImageWrap.BEHIND ? "1" : "0");
            writer.writeAttributeString("locked", "0");
            writer.writeAttributeString("layoutInCell", "1");
            writer.writeAttributeString("allowOverlap", "1");
            writer.writeStartElement("wp", "simplePos", WP);
            writer.writeAttributeString("x", "0");
            writer.writeAttributeString("y", "0");
            writer.writeEndElement();
            writeImagePositions(writer, placement);
        }

        writeImageExtent(writer, width, height);
        if (anchored) {
            writer.writeStartElement("wp", "effectExtent", WP);
            for (String side : new String[] { "l", "t", "r", "b" }) {
                writer.writeAttributeString(side, "0");
            }
            writer.writeEndElement();
            writeImageWrap(writer, wrap);
        }
    }

    /** The {@code wps:wsp} of a shape at an offset (EMU) in its parent: the drawing itself or a group. */
    private static void writeShapeBody(XmlWriter writer, DrawingShape shape, long offsetX, long offsetY, DocxWriteContext context, double insetScale) {
        writer.writeStartElement("wps", "wsp", WPS);
        writer.writeStartElement("wps", "cNvSpPr", WPS);
        if (shape.kind() == ShapeKind.TEXT_BOX) {
            writer.writeAttributeString("txBox", "1");
        }
        writer.writeEndElement();

        writer.writeStartElement("wps", "spPr", WPS);
        writer.writeStartElement("a", "xfrm", A);
        if (shape.rotation() != 0) {
            writer.writeAttributeString("rot", Long.toString((long) NetMath.round(shape.rotation() * 60000.0)));
        }

        writeDrawingPair(writer, "off", "x", "y", offsetX, offsetY);
        writeDrawingPair(writer, "ext", "cx", "cy", emu(shape.width()), emu(shape.height()));
        writer.writeEndElement();
        writeShapeGeometry(writer, shape);
        writeShapeColor(writer, "solidFill", shape.fill());
        if (shape.fill() == null) {
            writer.writeStartElement("a", "noFill", A);
            writer.writeEndElement();
        }

        writer.writeStartElement("a", "ln", A);
        Color outline = shape.outline();
        if (outline != null) {
            writer.writeAttributeString("w", Long.toString(emu(shape.outlineWidth())));
            writeShapeColor(writer, "solidFill", outline);
            if (shape.dash() != ShapeDash.SOLID) {
                writer.writeStartElement("a", "prstDash", A);
                writer.writeAttributeString("val", shape.dash() == ShapeDash.DASH ? "dash" : "sysDot");
                writer.writeEndElement();
            }
            // After the dash, as CT_LineProperties orders them.
            if (shape.kind() == ShapeKind.LINE || shape.kind() == ShapeKind.FREEFORM) {
                writeArrow(writer, "headEnd", shape.startArrow(), shape.startArrowWidth(), shape.startArrowLength());
                writeArrow(writer, "tailEnd", shape.endArrow(), shape.endArrowWidth(), shape.endArrowLength());
            }
        } else {
            writer.writeStartElement("a", "noFill", A);
            writer.writeEndElement();
        }
        writer.writeEndElement();
        writer.writeEndElement();

        if (TextBoxContent.hasLabelPlacement(shape)) {
            context.handler.report("DOCX: the alignment and offset of the label of a line are not written; Word draws no text on a line.");
        }

        List<Block> content = shape.content();
        if (content != null) {
            writer.writeStartElement("wps", "txbx", WPS);
            writer.writeStartElement("w", "txbxContent", W);
            for (Block block : content) {
                writeBlock(writer, block, Math.max(1, twips(shape.width())), context);
            }

            if (content.isEmpty()) {
                // A text box needs at least one paragraph.
                writer.writeStartElement("w", "p", W);
                writer.writeEndElement();
            }
            writer.writeEndElement();
            writer.writeEndElement();
        }

        writer.writeStartElement("wps", "bodyPr", WPS);
        if (shape.kind() == ShapeKind.TEXT_BOX && shape.textInsets() != null) {
            // The shape's own insets, shrunk with a shrunk diagram (an area's shapes keep theirs).
            PageMargins insets = shape.textInsets();
            double scale = insetScale > 0 && insetScale < 1 ? insetScale : 1;
            String[] names = { "lIns", "tIns", "rIns", "bIns" };
            Length[] values = { insets.left(), insets.top(), insets.right(), insets.bottom() };
            for (int i = 0; i < names.length; i++) {
                writer.writeAttributeString(names[i], Long.toString(DocxUnits.emu(values[i].points() * scale)));
            }
        } else if (insetScale < 1) {
            // A shrunk diagram shrinks the text margins too (Word's defaults: 0.1 in left and right, 0.05 in top and bottom).
            String[] names = { "lIns", "tIns", "rIns", "bIns" };
            int[] emus = { 91440, 45720, 91440, 45720 };
            for (int i = 0; i < names.length; i++) {
                writer.writeAttributeString(names[i], Long.toString((long) NetMath.roundAwayFromZero(emus[i] * insetScale)));
            }
        }
        if (shape.kind() == ShapeKind.TEXT_BOX && shape.growsWithText()) {
            // The box grows with its text; its extent is the least height.
            writer.writeStartElement("a", "spAutoFit", A);
            writer.writeEndElement();
        }
        writer.writeEndElement();
        writer.writeEndElement();
    }

    /**
     * A diagram (ADR-0030) or a positioned area (ADR-0048): an inline group of its shapes in a paragraph of its own,
     * scaled down to the available width. An area's text boxes have no inset and its paragraph no spacing, so it takes
     * its own height as in the PDF.
     */
    private static void writeShapeGroup(XmlWriter writer, ShapeGroup diagram, long availableWidth, DocxWriteContext context) {
        int drawingId = context.nextDrawingId();
        double scale = diagram.wrap() != ImageWrap.NONE ? 1 : Math.min(1.0, Math.max(1, availableWidth) / (double) twips(diagram.width()));
        long extentX = (long) NetMath.roundAwayFromZero(emu(diagram.width()) * scale);
        long extentY = (long) NetMath.roundAwayFromZero(emu(diagram.height()) * scale);
        writer.writeStartElement("w", "p", W);
        if (!diagram.isFigure() && diagram.wrap() == ImageWrap.NONE) {
            writer.writeStartElement("w", "pPr", W);
            writer.writeStartElement("w", "spacing", W);
            writer.writeAttributeString("w", "before", W, "0");
            writer.writeAttributeString("w", "after", W, "0");
            writer.writeAttributeString("w", "line", W, "240");
            writer.writeAttributeString("w", "lineRule", W, "auto");
            writer.writeEndElement();
            writer.writeEndElement();
        }
        writer.writeStartElement("w", "r", W);
        writer.writeStartElement("w", "drawing", W);
        writeDrawingStart(writer, diagram.wrap(), diagram.placement(), Length.fromPoints(extentX / 12700.0), Length.fromPoints(extentY / 12700.0));
        writer.writeStartElement("wp", "docPr", WP);
        writer.writeAttributeString("id", Integer.toString(drawingId));
        writer.writeAttributeString("name", (diagram.isFigure() ? "Diagram" : "Area") + " " + drawingId);
        if (diagram.altText() != null && !diagram.altText().isEmpty()) {
            writer.writeAttributeString("descr", XmlText.clean(diagram.altText(), context.xmlBehavior));
        }
        writer.writeEndElement();
        writer.writeStartElement("a", "graphic", A);
        writer.writeStartElement("a", "graphicData", A);
        writer.writeAttributeString("uri", WPG);
        writer.writeStartElement("wpg", "wgp", WPG);
        writer.writeStartElement("wpg", "cNvGrpSpPr", WPG);
        writer.writeEndElement();
        writer.writeStartElement("wpg", "grpSpPr", WPG);
        writer.writeStartElement("a", "xfrm", A);
        writeDrawingPair(writer, "off", "x", "y", 0, 0);
        writeDrawingPair(writer, "ext", "cx", "cy", extentX, extentY);
        writeDrawingPair(writer, "chOff", "x", "y", 0, 0);
        // The shapes themselves are scaled (text included); scaling only the group would leave the text at full size.
        writeDrawingPair(writer, "chExt", "cx", "cy", extentX, extentY);
        writer.writeEndElement();
        writer.writeEndElement();
        for (PlacedShape placed : DiagramLayout.scale(diagram.shapes(), scale)) {
            writeShapeBody(writer, placed.shape(), emu(placed.x()), emu(placed.y()), context, diagram.isFigure() ? scale : 0);
        }
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeDrawingPair(XmlWriter writer, String element, String first, String second, long a, long b) {
        writer.writeStartElement("a", element, A);
        writer.writeAttributeString(first, Long.toString(a));
        writer.writeAttributeString(second, Long.toString(b));
        writer.writeEndElement();
    }

    private static void writeArrow(XmlWriter writer, String name, ShapeArrow arrow, ShapeArrowSize width, ShapeArrowSize length) {
        if (arrow == ShapeArrow.NONE) {
            return;
        }
        writer.writeStartElement("a", name, A);
        writer.writeAttributeString("type", switch (arrow) {
            case TRIANGLE -> "triangle";
            case STEALTH -> "stealth";
            case DIAMOND -> "diamond";
            case OVAL -> "oval";
            default -> "arrow";
        });
        // Medium is Word's default and left out (CT_LineEndProperties: type, w, len).
        if (width != ShapeArrowSize.MEDIUM) {
            writer.writeAttributeString("w", width == ShapeArrowSize.SMALL ? "sm" : "lg");
        }
        if (length != ShapeArrowSize.MEDIUM) {
            writer.writeAttributeString("len", length == ShapeArrowSize.SMALL ? "sm" : "lg");
        }
        writer.writeEndElement();
    }

    private static void writeShapeColor(XmlWriter writer, String element, Color color) {
        if (color == null) {
            return;
        }
        writer.writeStartElement("a", element, A);
        writer.writeStartElement("a", "srgbClr", A);
        writer.writeAttributeString("val", color.toString().substring(1));
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeShapeGeometry(XmlWriter writer, DrawingShape shape) {
        List<ShapePathStep> path = shape.path();
        if (path == null) {
            String preset = switch (shape.kind()) {
                case LINE -> "line";
                case ROUND_RECTANGLE -> "roundRect";
                case ELLIPSE -> "ellipse";
                default -> "rect";
            };
            writer.writeStartElement("a", "prstGeom", A);
            writer.writeAttributeString("prst", preset);
            writer.writeStartElement("a", "avLst", A);
            writer.writeEndElement();
            writer.writeEndElement();
            return;
        }

        writer.writeStartElement("a", "custGeom", A);
        for (String empty : new String[] { "avLst", "gdLst", "ahLst", "cxnLst" }) {
            writer.writeStartElement("a", empty, A);
            writer.writeEndElement();
        }

        writer.writeStartElement("a", "rect", A);
        writer.writeAttributeString("l", "0");
        writer.writeAttributeString("t", "0");
        writer.writeAttributeString("r", "r");
        writer.writeAttributeString("b", "b");
        writer.writeEndElement();
        writer.writeStartElement("a", "pathLst", A);
        writer.writeStartElement("a", "path", A);
        writer.writeAttributeString("w", Long.toString(emu(shape.width())));
        writer.writeAttributeString("h", Long.toString(emu(shape.height())));
        for (ShapePathStep step : path) {
            switch (step.command()) {
                case MOVE_TO, LINE_TO -> {
                    writer.writeStartElement("a", step.command() == ShapePathCommand.MOVE_TO ? "moveTo" : "lnTo", A);
                    writePathPoint(writer, step.x(), step.y());
                    writer.writeEndElement();
                }
                case CUBIC_TO -> {
                    writer.writeStartElement("a", "cubicBezTo", A);
                    writePathPoint(writer, step.x1(), step.y1());
                    writePathPoint(writer, step.x2(), step.y2());
                    writePathPoint(writer, step.x(), step.y());
                    writer.writeEndElement();
                }
                default -> {
                    writer.writeStartElement("a", "close", A);
                    writer.writeEndElement();
                }
            }
        }
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writePathPoint(XmlWriter writer, Length x, Length y) {
        writer.writeStartElement("a", "pt", A);
        writer.writeAttributeString("x", Long.toString(emu(x)));
        writer.writeAttributeString("y", Long.toString(emu(y)));
        writer.writeEndElement();
    }

    private static void writePageBreak(XmlWriter writer) {
        writeBreakParagraph(writer, "page");
    }

    private static void writeColumnBreak(XmlWriter writer) {
        writeBreakParagraph(writer, "column");
    }

    private static void writeBreakParagraph(XmlWriter writer, String type) {
        writer.writeStartElement("w", "p", W);
        writer.writeStartElement("w", "r", W);
        writer.writeStartElement("w", "br", W);
        writeWAttribute(writer, "type", type);
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    /** {@code TryResolve} with its out values: the paragraph itself and no inherited base when it names no edited style. */
    private static ParagraphStyleResolver.Resolution resolve(ParagraphStyle paragraph, ParagraphStyle sourceBase, List<ParagraphStyle> styles,
            List<ParagraphStyle> sourceStyles) {
        ParagraphStyleResolver.Resolution resolution = ParagraphStyleResolver.tryResolve(paragraph, sourceBase, styles, sourceStyles);
        return resolution != null ? resolution : new ParagraphStyleResolver.Resolution(paragraph, null);
    }

    /** The numbering of a list paragraph: level and numId. */
    record ListNumbering(int ilvl, int numId) {}

    private static void writeParagraph(XmlWriter writer, Paragraph paragraph, DocxWriteContext context, boolean compact) {
        writeParagraph(writer, paragraph, context, compact, null, null);
    }

    /** A paragraph with runs outside its content, as the start of a field whose result runs over several paragraphs (both may be null). */
    private static void writeParagraph(XmlWriter writer, Paragraph paragraph, DocxWriteContext context, boolean compact, Consumer<XmlWriter> before,
            Consumer<XmlWriter> after) {
        ParagraphStyleResolver.Resolution resolution = resolve(paragraph.style(), paragraph.sourceStyleBase(), context.styles, context.sourceStyles);
        writeParagraph(writer, resolution.effective(), paragraph.inlines(), context, null, compact, resolution.inheritedBase(), before, after);
    }

    private static void writeParagraph(XmlWriter writer, ParagraphStyle style, List<Inline> inlines, DocxWriteContext context) {
        writeParagraph(writer, style, inlines, context, null, false, null);
    }

    private static void writeParagraph(XmlWriter writer, ParagraphStyle style, List<Inline> inlines, DocxWriteContext context,
            ListNumbering numbering, boolean compact, ParagraphStyle inheritedBase) {
        writeParagraph(writer, style, inlines, context, numbering, compact, inheritedBase, null, null);
    }

    private static void writeParagraph(XmlWriter writer, ParagraphStyle style, List<Inline> inlines, DocxWriteContext context,
            ListNumbering numbering, boolean compact, ParagraphStyle inheritedBase, Consumer<XmlWriter> before, Consumer<XmlWriter> after) {
        writer.writeStartElement("w", "p", W);
        writeParagraphProperties(writer, style, numbering, compact, inheritedBase, context);
        if (before != null) {
            before.accept(writer);
        }

        ParagraphStyle previousParagraph = context.paragraph;
        context.paragraph = style;
        // A tracked change that runs on from the previous paragraph is opened again here (ADR-0027).
        DocxRevisions.resume(writer, context);
        for (Inline inline : inlines) {
            writeInline(writer, inline, context);
        }

        DocxRevisions.suspend(writer, context);
        if (after != null) {
            after.accept(writer);
        }
        context.paragraph = previousParagraph;
        writer.writeEndElement();
    }

    /**
     * The run formatting the runs of the paragraph inherit: its style when the paragraph references it by name (then
     * Word applies the {@code w:rPr} of the style), otherwise nothing (ADR-0010).
     */
    private static RunFormat runBaseOf(DocxWriteContext context) {
        ParagraphStyle style = context.paragraph;
        return style != null && style.styleName() != null && !style.styleName().isEmpty() && RunFormat.hasFormatting(style)
                ? RunFormat.of(style)
                : RunFormat.EMPTY;
    }

    @SuppressWarnings("try") // the scope only restores the spacing rule on close
    private static void writeListBlock(XmlWriter writer, ListBlock list, long availableWidth, DocxWriteContext context) {
        // Lists with the same numbering definition share their numbering and continue each other, as in ODT and PDF.
        int numId = context.numId(list);

        // The level follows the actual nesting; NestingLevel can increase it and selects the level of the definition.
        int level = Math.max(list.nestingLevel(), context.listLevel + 1);
        int ilvl = Math.clamp(level - 1, 0, 8);
        int parentLevel = context.listLevel;
        context.listLevel = level;
        NumberingLevel spec = context.numbering.definition(list).levels().get(ilvl);
        try (ParagraphSpacing.Scope spacing = context.spacing.enterList(list)) {
            for (ListItem item : list.items()) {
                boolean wroteContent = false;

                for (Block block : item.blocks()) {
                    if (!wroteContent && block instanceof Paragraph paragraph) {
                        writeParagraph(writer, itemStyle(spec, ilvl, paragraph.style()), paragraph.inlines(), context, new ListNumbering(ilvl, numId),
                                context.spacing.isCompact(paragraph), null);
                        wroteContent = true;
                    } else if (!wroteContent && block instanceof Heading heading) {
                        writeParagraph(writer, itemStyle(spec, ilvl, heading.style()), heading.inlines(), context, new ListNumbering(ilvl, numId), false, null);
                        wroteContent = true;
                    } else if (block instanceof Paragraph continuation) {
                        // Further paragraphs of the item line up with its text.
                        ParagraphStyleResolver.Resolution resolution = resolve(continuation.style(), continuation.sourceStyleBase(), context.styles, context.sourceStyles);
                        ParagraphStyle effective = resolution.effective();
                        ParagraphStyle indented = effective.withLeftIndent(Length.fromPoints(ListIndents.itemLeft(spec, ilvl, effective)));
                        writeParagraph(writer, indented, continuation.inlines(), context, null, context.spacing.isCompact(continuation),
                                resolution.inheritedBase());
                    } else {
                        writeBlock(writer, block, availableWidth, context);
                    }
                }

                // An item that only carries a nested list (ODT writes deeper levels so: a text:list-item holding a text:list) has
                // no paragraph and no number of its own; an empty numbered paragraph after the nested list would be one more item.
                if (!wroteContent && (item.blocks().isEmpty() || !item.blocks().stream().allMatch(block -> block instanceof ListBlock))) {
                    writeParagraph(writer, ParagraphStyle.DEFAULT, List.of(), context, new ListNumbering(ilvl, numId), true, null);
                }
            }
        }

        context.listLevel = parentLevel;
    }

    /** The item's left indent adds to the level's ({@link ListIndents}); {@code w:ind} states the sum. */
    private static ParagraphStyle itemStyle(NumberingLevel spec, int ilvl, ParagraphStyle style) {
        return style.leftIndent() == null ? style : style.withLeftIndent(Length.fromPoints(ListIndents.itemLeft(spec, ilvl, style)));
    }

    private static void writeTableBlock(XmlWriter writer, TableBlock table, long availableWidth, DocxWriteContext context) {
        int columns = TableLayout.logicalColumns(table);
        if (columns == 0) {
            return;
        }

        // OF-B04: a Word table has no rounded corners (a cell is a rectangle).
        if (table.cornerRadius() != null && table.cornerRadius().points() > 0) {
            context.handler.report("DOCX: rounded table corners are not supported; the table is written with square corners.");
        }

        double availablePoints = availableWidth / 20.0;
        double[] resolved = TableLayout.resolveColumnWidthsWithPercent(table, columns, availablePoints);
        long[] widths = new long[columns];
        for (int column = 0; column < columns; column++) {
            widths[column] = (long) NetMath.roundAwayFromZero(resolved[column] * 20.0);
        }

        writer.writeStartElement("w", "tbl", W);

        writer.writeStartElement("w", "tblPr", W);
        TableStyle style = table.style();
        if (style != null) {
            writer.writeStartElement("w", "tblStyle", W);
            writeWAttribute(writer, "val", style.name());
            writer.writeEndElement();
        }

        writer.writeStartElement("w", "tblW", W);
        // Percent columns need a percent table, or Word measures them against an automatic width.
        Double percent = table.columnWidthPercents() == null ? table.widthPercent()
                : (table.widthPercent() != null ? table.widthPercent() : Double.valueOf(100));
        if (percent != null) {
            writeWAttribute(writer, "w", (long) NetMath.roundAwayFromZero(percent * 50.0));
            writeWAttribute(writer, "type", "pct");
        } else {
            writeWAttribute(writer, "w", 0L);
            writeWAttribute(writer, "type", "auto");
        }
        writer.writeEndElement();
        if (table.leftIndent() != null) {
            writer.writeStartElement("w", "tblInd", W);
            writeWAttribute(writer, "w", twips(table.leftIndent()));
            writeWAttribute(writer, "type", "dxa");
            writer.writeEndElement();
        }

        writeTableBorders(writer, table.border() != null ? table.border() : (style != null ? style.border() : null));
        if (table.fixedColumnWidths() || TableLayout.usesAutoFit(table)) {
            writer.writeStartElement("w", "tblLayout", W);
            writeWAttribute(writer, "type", table.fixedColumnWidths() ? "fixed" : "autofit");
            writer.writeEndElement();
        }

        writeTableCellMargins(writer, "tblCellMar", TableLayout.cellPadding(table, null));
        if (style != null) {
            // Only the areas the model applies: a first row counts as header when it is marked so.
            boolean firstRow = table.rows().get(0).isHeader();
            boolean lastRow = style.lastRow() != null || style.lastRowBackground() != null;
            boolean firstColumn = style.firstColumn() != null || style.firstColumnBackground() != null;
            boolean lastColumn = style.lastColumn() != null || style.lastColumnBackground() != null;
            int look = 0x0400 | (firstRow ? 0x20 : 0) | (lastRow ? 0x40 : 0) | (firstColumn ? 0x80 : 0) | (lastColumn ? 0x100 : 0);
            writer.writeStartElement("w", "tblLook", W);
            writeWAttribute(writer, "val", String.format(Locale.ROOT, "%04X", look));
            writeWAttribute(writer, "firstRow", firstRow ? "1" : "0");
            writeWAttribute(writer, "lastRow", lastRow ? "1" : "0");
            writeWAttribute(writer, "firstColumn", firstColumn ? "1" : "0");
            writeWAttribute(writer, "lastColumn", lastColumn ? "1" : "0");
            writeWAttribute(writer, "noHBand", "0");
            writeWAttribute(writer, "noVBand", "1");
            writer.writeEndElement();
        }
        writer.writeEndElement();

        writer.writeStartElement("w", "tblGrid", W);
        for (long width : widths) {
            writer.writeStartElement("w", "gridCol", W);
            writeWAttribute(writer, "w", width);
            writer.writeEndElement();
        }
        writer.writeEndElement();

        int rowIndex = 0;
        int[] remaining = new int[widths.length];
        int[] coveredSpans = new int[widths.length];
        for (TableRow row : table.rows()) {
            Color conditional = row.isHeader()
                    ? (style != null ? style.headerBackground() : null)
                    : TableConditionalStyle.isBanded(table, rowIndex) ? (style != null ? style.bandBackground() : null) : null;
            writeTableRow(writer, row, widths, table, context, conditional, remaining, coveredSpans, rowIndex == table.rows().size() - 1);
            rowIndex++;
        }

        writer.writeEndElement();
    }

    private static void writeTableOfContents(XmlWriter writer, TableOfContents toc, DocxWriteContext context) {
        if (toc.title() != null && !toc.title().isEmpty()) {
            writeParagraph(writer, ParagraphStyle.DEFAULT.withStyleName("TOCHeading"), List.of(new TextRun(toc.title())), context);
        }

        // TOC field so that Word fills in the page numbers on update.
        String instruction = " TOC \\o \"1-" + toc.maxLevel() + "\" \\h \\z \\u ";
        List<Paragraph> entries = toc.entries();
        if (entries != null && !entries.isEmpty()) {
            // The entries the source showed are the field's result, as Word writes it: the field begins in the first entry
            // and ends in the last.
            Consumer<XmlWriter> begin = field -> {
                writeFieldRun(field, "begin", null);
                writeFieldRun(field, null, instruction);
                writeFieldRun(field, "separate", null);
            };
            for (int index = 0; index < entries.size(); index++) {
                writeParagraph(writer, entries.get(index), context, false, index == 0 ? begin : null,
                        index == entries.size() - 1 ? field -> writeFieldRun(field, "end", null) : null);
            }
            return;
        }

        writer.writeStartElement("w", "p", W);
        writeFieldRun(writer, "begin", null);
        writeFieldRun(writer, null, instruction);
        writeFieldRun(writer, "separate", null);
        writer.writeEndElement();

        for (HeadingScan.Entry heading : context.headings()) {
            if (heading.level() > toc.maxLevel()) {
                continue;
            }

            writer.writeStartElement("w", "p", W);
            writer.writeStartElement("w", "pPr", W);
            writer.writeStartElement("w", "ind", W);
            writeWAttribute(writer, "left", (long) ((heading.level() - 1) * 360));
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeStartElement("w", "r", W);
            writer.writeStartElement("w", "t", W);
            writer.writeAttributeString("xml", "space", null, "preserve");
            writer.writeString(XmlText.clean(heading.text(), context.xmlBehavior));
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();
        }

        writer.writeStartElement("w", "p", W);
        writeFieldRun(writer, "end", null);
        writer.writeEndElement();
    }

    /**
     * A table of figures: a {@code TOC \c} field over the captions of one label; the cached entries are the caption
     * texts and the application fills in the page numbers on update.
     */
    private static void writeTableOfFigures(XmlWriter writer, TableOfFigures figures, DocxWriteContext context) {
        if (figures.title() != null && !figures.title().isEmpty()) {
            writeParagraph(writer, ParagraphStyle.DEFAULT.withStyleName("TOCHeading"), List.of(new TextRun(figures.title())), context);
        }

        List<String> captions = new ArrayList<>();
        if (context.document() != null) {
            for (FigureIndexScan.Caption caption : FigureIndexScan.captions(context.document(), figures.label())) {
                captions.add(caption.text());
            }
        }
        writeListField(writer, " TOC \\h \\z \\c \"" + figures.label() + "\" ", captions, 0, context);
    }

    /**
     * An alphabetical index: an {@code INDEX} field over the {@code XE} entries; the cached entries are the sorted
     * entries and the application fills in the page numbers on update.
     */
    private static void writeAlphabeticalIndex(XmlWriter writer, AlphabeticalIndex index, DocxWriteContext context) {
        if (index.title() != null && !index.title().isEmpty()) {
            writeParagraph(writer, ParagraphStyle.DEFAULT.withStyleName("TOCHeading"), List.of(new TextRun(index.title())), context);
        }

        List<FigureIndexScan.Entry> entries = context.document() != null ? FigureIndexScan.entries(context.document()) : List.of();
        // A main entry appears once, followed by its sub entries.
        List<String> texts = new ArrayList<>();
        List<Integer> levels = new ArrayList<>();
        String previous = null;
        for (FigureIndexScan.Entry entry : entries) {
            if (!entry.text().equals(previous)) {
                texts.add(entry.text());
                levels.add(0);
                previous = entry.text();
            }

            if (entry.subText() != null) {
                texts.add(entry.subText());
                levels.add(1);
            }
        }

        writeListField(writer, " INDEX \\h \"A\" \\c \"1\" ", texts, 0, context, levels);
    }

    private static void writeListField(XmlWriter writer, String instruction, List<String> entries, int baseIndent, DocxWriteContext context) {
        writeListField(writer, instruction, entries, baseIndent, context, null);
    }

    /** A field over several cached paragraphs (table of figures, index): begin, entries, end. */
    private static void writeListField(XmlWriter writer, String instruction, List<String> entries, int baseIndent,
            DocxWriteContext context, List<Integer> levels) {
        writer.writeStartElement("w", "p", W);
        writeFieldRun(writer, "begin", null);
        writeFieldRun(writer, null, instruction);
        writeFieldRun(writer, "separate", null);
        writer.writeEndElement();

        int position = 0;
        for (String entry : entries) {
            int level = levels == null ? 0 : levels.get(position++);
            writer.writeStartElement("w", "p", W);
            writer.writeStartElement("w", "pPr", W);
            writer.writeStartElement("w", "ind", W);
            writeWAttribute(writer, "left", (long) (baseIndent + (level * 360)));
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeStartElement("w", "r", W);
            writer.writeStartElement("w", "t", W);
            writer.writeAttributeString("xml", "space", null, "preserve");
            writer.writeString(XmlText.clean(entry, context.xmlBehavior));
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();
        }

        writer.writeStartElement("w", "p", W);
        writeFieldRun(writer, "end", null);
        writer.writeEndElement();
    }

    private static String escapeIndexText(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"").replace(":", "\\:");
    }

    /**
     * An index entry is a hidden {@code XE} field (Word shows it only with the formatting marks): the main entry and
     * the sub entry are separated by a colon, a quotation mark, a backslash and a colon inside an entry are escaped.
     */
    private static void writeIndexEntry(XmlWriter writer, IndexEntry entry) {
        String code = entry.subText() == null ? escapeIndexText(entry.text()) : escapeIndexText(entry.text()) + ":" + escapeIndexText(entry.subText());
        String[][] parts = { { "begin", null }, { null, " XE \"" + code + "\" " }, { "end", null } };
        for (String[] part : parts) {
            writer.writeStartElement("w", "r", W);
            writer.writeStartElement("w", "rPr", W);
            writeEmptyElement(writer, "vanish");
            writer.writeEndElement();
            if (part[0] != null) {
                writeFieldChar(writer, part[0]);
            } else {
                writer.writeStartElement("w", "instrText", W);
                writer.writeAttributeString("xml", "space", null, "preserve");
                writer.writeString(part[1]);
                writer.writeEndElement();
            }
            writer.writeEndElement();
        }
    }

    private static void writeFieldRun(XmlWriter writer, String fldCharType, String instruction) {
        writer.writeStartElement("w", "r", W);
        if (fldCharType != null) {
            writer.writeStartElement("w", "fldChar", W);
            writeWAttribute(writer, "fldCharType", fldCharType);
            writer.writeEndElement();
        } else if (instruction != null) {
            writer.writeStartElement("w", "instrText", W);
            writer.writeAttributeString("xml", "space", null, "preserve");
            writer.writeString(instruction);
            writer.writeEndElement();
        }
        writer.writeEndElement();
    }

    private static void writeTableBorders(XmlWriter writer, ParagraphBorder border) {
        writer.writeStartElement("w", "tblBorders", W);
        for (String side : new String[] { "top", "left", "bottom", "right", "insideH", "insideV" }) {
            writer.writeStartElement("w", side, W);
            if (border != null && border.style() == BorderStyle.NONE) {
                writeWAttribute(writer, "val", "nil");
            } else if (border == null) {
                writeWAttribute(writer, "val", "single");
                writeWAttribute(writer, "sz", (long) NetMath.roundAwayFromZero(Typography.TABLE_BORDER_WIDTH.points() * 8));
                writeWAttribute(writer, "space", "0");
                writeWAttribute(writer, "color", "auto");
            } else {
                writeWAttribute(writer, "val", borderValue(border.style()));
                writeWAttribute(writer, "sz", DocxUnits.scaled(border.width().points(), 8));
                writeWAttribute(writer, "space", "0");
                writeWAttribute(writer, "color", hexColor(border.color()));
            }
            writer.writeEndElement();
        }
        writer.writeEndElement();
    }

    private static void writeTableCellMargins(XmlWriter writer, String element, TableLayout.Padding padding) {
        writer.writeStartElement("w", element, W);
        long vertical = twips(padding.vertical());
        long horizontal = twips(padding.horizontal());
        writeCellMargin(writer, "top", vertical);
        writeCellMargin(writer, "left", horizontal);
        writeCellMargin(writer, "bottom", vertical);
        writeCellMargin(writer, "right", horizontal);
        writer.writeEndElement();
    }

    private static void writeCellMargin(XmlWriter writer, String side, long twips) {
        writer.writeStartElement("w", side, W);
        writeWAttribute(writer, "w", twips);
        writeWAttribute(writer, "type", "dxa");
        writer.writeEndElement();
    }

    private static long sum(long[] values) {
        long total = 0;
        for (long value : values) {
            total += value;
        }
        return total;
    }

    private static void writeTableRow(XmlWriter writer, TableRow row, long[] widths, TableBlock table, DocxWriteContext context,
            Color conditionalBackground, int[] remaining, int[] coveredSpans, boolean isLastRow) {
        writer.writeStartElement("w", "tr", W);

        if (row.isHeader() || row.height() != null || row.keepTogether()) {
            writer.writeStartElement("w", "trPr", W);
            if (row.keepTogether()) {
                writeEmptyElement(writer, "cantSplit");
            }

            if (row.isHeader()) {
                writeEmptyElement(writer, "tblHeader");
            }

            if (row.height() != null) {
                writer.writeStartElement("w", "trHeight", W);
                writeWAttribute(writer, "val", twips(row.height()));
                writeWAttribute(writer, "hRule", row.heightRule() == TableRowHeightRule.EXACTLY ? "exact" : "atLeast");
                writer.writeEndElement();
            }
            writer.writeEndElement();
        }

        TableStyle style = table.style();
        int cellIndex = 0;
        int column = 0;
        while (column < widths.length) {
            if (remaining[column] > 0) {
                // The continuation spans the same columns as the cell it continues.
                int covered = Math.clamp(coveredSpans[column], 1, widths.length - column);
                long coveredWidth = 0L;
                for (int offset = 0; offset < covered; offset++) {
                    remaining[column + offset] = Math.max(0, remaining[column + offset] - 1);
                    coveredWidth += widths[column + offset];
                }

                writeMergedCell(writer, coveredWidth, covered, sum(widths), table);
                column += covered;
                continue;
            }

            if (cellIndex >= row.cells().size()) {
                column++;
                continue;
            }

            TableCell cell = row.cells().get(cellIndex++);
            int span = Math.min(cell.columnSpan(), Math.max(1, widths.length - column));
            long width = 0L;
            for (int index = 0; index < span; index++) {
                width += widths[Math.min(column + index, widths.length - 1)];
            }

            if (cell.rowSpan() > 1) {
                coveredSpans[column] = span;
                for (int offset = 0; offset < span && column + offset < widths.length; offset++) {
                    remaining[column + offset] = cell.rowSpan() - 1;
                }
            }

            Color styleBackground = conditionalBackground;
            if (!row.isHeader() && column == 0 && style != null && style.firstColumnBackground() != null) {
                styleBackground = style.firstColumnBackground();
            } else if (!row.isHeader() && column + span - 1 == widths.length - 1 && style != null && style.lastColumnBackground() != null) {
                styleBackground = style.lastColumnBackground();
            }

            if (isLastRow && !row.isHeader() && style != null && style.lastRowBackground() != null) {
                styleBackground = style.lastRowBackground();
            }

            writeTableCell(writer, cell, width, sum(widths), span, table, context, styleBackground, cell.rowSpan() > 1);
            column += span;
        }

        writer.writeEndElement();
    }

    /** A cell's {@code w:tcW}: twips, or fiftieths of a percent of the table for percent columns. */
    private static void writeCellWidth(XmlWriter writer, long width, long tableWidth, TableBlock table) {
        writer.writeStartElement("w", "tcW", W);
        if (TableLayout.usesAutoFit(table)) {
            // Word sizes the columns by their content; the grid holds only a first estimate.
            writeWAttribute(writer, "w", 0L);
            writeWAttribute(writer, "type", "auto");
        } else if (table.columnWidthPercents() != null && tableWidth > 0) {
            writeWAttribute(writer, "w", (long) NetMath.roundAwayFromZero(width * 5000.0 / tableWidth));
            writeWAttribute(writer, "type", "pct");
        } else {
            writeWAttribute(writer, "w", width);
            writeWAttribute(writer, "type", "dxa");
        }
        writer.writeEndElement();
    }

    private static void writeMergedCell(XmlWriter writer, long width, int span, long tableWidth, TableBlock table) {
        writer.writeStartElement("w", "tc", W);
        writer.writeStartElement("w", "tcPr", W);
        writeCellWidth(writer, width, tableWidth, table);
        if (span > 1) {
            writeValElement(writer, "gridSpan", Integer.toString(span));
        }

        writeEmptyElement(writer, "vMerge");
        writer.writeEndElement();
        writer.writeStartElement("w", "p", W);
        writer.writeEndElement();
        writer.writeEndElement();
    }

    @SuppressWarnings("try") // the scope only restores the spacing rule on close
    private static void writeTableCell(XmlWriter writer, TableCell cell, long width, long tableWidth, int span, TableBlock table,
            DocxWriteContext context, Color conditionalBackground, boolean restart) {
        writer.writeStartElement("w", "tc", W);

        writer.writeStartElement("w", "tcPr", W);
        writeCellWidth(writer, width, tableWidth, table);

        if (span > 1) {
            writeValElement(writer, "gridSpan", Integer.toString(span));
        }

        if (restart) {
            writer.writeStartElement("w", "vMerge", W);
            writeWAttribute(writer, "val", "restart");
            writer.writeEndElement();
        }

        if (cell.borders() != null) {
            writeCellBorders(writer, cell.borders());
        }

        Color background = cell.background() != null ? cell.background() : conditionalBackground;
        if (background != null) {
            writer.writeStartElement("w", "shd", W);
            writeWAttribute(writer, "val", "clear");
            writeWAttribute(writer, "color", "auto");
            writeWAttribute(writer, "fill", hexColor(background));
            writer.writeEndElement();
        }

        if (cell.padding() != null || cell.paddingHorizontal() != null || cell.paddingVertical() != null
                || table.cellPadding() != null || table.cellPaddingHorizontal() != null || table.cellPaddingVertical() != null) {
            writeTableCellMargins(writer, "tcMar", TableLayout.cellPadding(table, cell));
        }

        if (cell.verticalAlignment() != TableCellVerticalAlignment.TOP) {
            writeValElement(writer, "vAlign", cell.verticalAlignment() == TableCellVerticalAlignment.CENTER ? "center" : "bottom");
        }
        writer.writeEndElement();

        // lists in cells start again at the top level; cells are compact.
        int parentLevel = context.listLevel;
        context.listLevel = 0;
        try (ParagraphSpacing.Scope spacing = context.spacing.enterCompact()) {
            for (Block block : cell.blocks()) {
                switch (block) {
                    case Paragraph paragraph -> {
                        ParagraphStyleResolver.Resolution resolution = resolve(paragraph.style(), paragraph.sourceStyleBase(), context.styles, context.sourceStyles);
                        writeParagraph(writer, TableLayout.cellParagraphStyle(resolution.effective(), cell), paragraph.inlines(), context,
                                null, true, resolution.inheritedBase());
                    }
                    case Heading heading -> writeParagraph(writer, TableLayout.cellParagraphStyle(heading.style(), cell), heading.inlines(), context);
                    case Equation equation when context.bandName == null ->
                        // LibreOffice drops an m:oMathPara that is the only content of a paragraph in a table cell; an
                        // empty run before it keeps the formula (Word shows the same either way).
                        DocxMath.write(writer, equation, true);
                    default -> writeBlock(writer, block, width, context);
                }
            }

            context.listLevel = parentLevel;
        }

        // ECMA-376 requires that a cell ends with a paragraph (also after a nested table or an empty list).
        if (!ClosingParagraph.endsWithParagraph(cell.blocks(), context.bandName != null)) {
            writer.writeStartElement("w", "p", W);
            writer.writeEndElement();
        }

        writer.writeEndElement();
    }

    /** Writes one side of the page border (phase AJ, AJ05). A side without a border is written as "nil", as Word does. */
    private static void writePageBorderSide(XmlWriter writer, String side, ParagraphBorder border, long space) {
        writer.writeStartElement("w", side, W);
        if (border == null || border.style() == BorderStyle.NONE) {
            writeWAttribute(writer, "val", "nil");
        } else {
            writeWAttribute(writer, "val", borderValue(border.style()));
            writeWAttribute(writer, "sz", DocxUnits.scaled(border.width().points(), 8));
            writeWAttribute(writer, "space", space);
            writeWAttribute(writer, "color", hexColor(border.color()));
        }
        writer.writeEndElement();
    }

    private static void writeCellBorders(XmlWriter writer, ParagraphBorders borders) {
        writer.writeStartElement("w", "tcBorders", W);
        writeCellBorder(writer, "top", borders.top());
        writeCellBorder(writer, "left", borders.left());
        writeCellBorder(writer, "bottom", borders.bottom());
        writeCellBorder(writer, "right", borders.right());
        writer.writeEndElement();
    }

    private static void writeCellBorder(XmlWriter writer, String side, ParagraphBorder border) {
        if (border == null) {
            return;
        }

        writer.writeStartElement("w", side, W);
        if (border.style() == BorderStyle.NONE) {
            writeWAttribute(writer, "val", "nil");
            writer.writeEndElement();
            return;
        }
        writeWAttribute(writer, "val", borderValue(border.style()));
        writeWAttribute(writer, "sz", DocxUnits.scaled(border.width().points(), 8));
        writeWAttribute(writer, "space", "0");
        writeWAttribute(writer, "color", hexColor(border.color()));
        writer.writeEndElement();
    }

    private static void writeParagraphProperties(XmlWriter writer, ParagraphStyle style, ListNumbering numbering, boolean compact,
            ParagraphStyle inheritedBase, DocxWriteContext markContext) {
        writer.writeStartElement("w", "pPr", W);

        if (style.styleName() != null && !style.styleName().isEmpty()) {
            writeValElement(writer, "pStyle", DocxStyleNames.id(style.styleName()));
        }

        // ADR-0011: a paragraph that references a named style states only its direct formatting.
        if (style.keepWithNext() != null && overrides(style.keepWithNext(), inheritedBase != null ? inheritedBase.keepWithNext() : null)) {
            writeToggle(writer, "keepNext", style.keepWithNext());
        }

        if (style.keepTogether() != null && overrides(style.keepTogether(), inheritedBase != null ? inheritedBase.keepTogether() : null)) {
            writeToggle(writer, "keepLines", style.keepTogether());
        }

        if (style.pageBreakBefore() != null && overrides(style.pageBreakBefore(), inheritedBase != null ? inheritedBase.pageBreakBefore() : null)) {
            writeToggle(writer, "pageBreakBefore", style.pageBreakBefore());
        }

        // Word takes a missing w:widowControl as on: only an explicit off is written.
        if (style.widowControl() != null && overrides(style.widowControl(), inheritedOr(inheritedBase != null ? inheritedBase.widowControl() : null, true))) {
            writeToggle(writer, "widowControl", style.widowControl());
        }

        if (numbering != null) {
            writer.writeStartElement("w", "numPr", W);
            writeValElement(writer, "ilvl", Integer.toString(numbering.ilvl()));
            writeValElement(writer, "numId", Integer.toString(numbering.numId()));
            writer.writeEndElement();
        }

        if (style.borders() != null && overrides(style.borders(), inheritedBase != null ? inheritedBase.borders() : null)) {
            writeParagraphBorders(writer, style.borders());
        }

        if (style.background() != null && overrides(style.background(), inheritedBase != null ? inheritedBase.background() : null)) {
            writeParagraphShading(writer, style.background());
        }

        // w:tabs needs at least one w:tab: an explicit empty list clears the stops it would inherit (from the source base, else
        // from its named style), and with none to clear nothing is written.
        List<TabStop> tabStops = style.tabStops();
        List<TabStop> clearBasis = inheritedBase != null ? inheritedBase.tabStops() : null;
        if (clearBasis == null && style.styleName() != null && !style.styleName().isEmpty() && markContext != null) {
            clearBasis = markContext.styles.stream().filter(item -> style.styleName().equals(item.styleName())).findFirst().map(ParagraphStyle::tabStops).orElse(null);
        }
        if (tabStops != null && (inheritedBase == null || !ParagraphStyleResolver.sameTabStops(tabStops, inheritedBase.tabStops()))
                && (!tabStops.isEmpty() || clearBasis != null && !clearBasis.isEmpty())) {
            writer.writeStartElement("w", "tabs", W);
            for (TabStop tab : tabStops) {
                writer.writeStartElement("w", "tab", W);
                writeWAttribute(writer, "val", tabValue(tab.alignment()));
                writeWAttribute(writer, "pos", twips(tab.position()));
                writeWAttribute(writer, "leader", tabLeaderValue(tab.leader()));
                writer.writeEndElement();
            }

            clearInheritedTabStops(writer, tabStops, clearBasis);
            writer.writeEndElement();
        }

        // Word takes a missing w:autoSpaceDE/w:autoSpaceDN as on: only an explicit off is written (schema order: before bidi).
        if (style.eastAsianLatinSpacing() != null
                && overrides(style.eastAsianLatinSpacing(), inheritedOr(inheritedBase != null ? inheritedBase.eastAsianLatinSpacing() : null, true))) {
            writeToggle(writer, "autoSpaceDE", style.eastAsianLatinSpacing());
        }

        if (style.eastAsianDigitSpacing() != null
                && overrides(style.eastAsianDigitSpacing(), inheritedOr(inheritedBase != null ? inheritedBase.eastAsianDigitSpacing() : null, true))) {
            writeToggle(writer, "autoSpaceDN", style.eastAsianDigitSpacing());
        }

        Boolean rightToLeft = style.rightToLeft();
        if (rightToLeft != null && (inheritedBase == null || !rightToLeft.equals(inheritedBase.rightToLeft()))) {
            if (rightToLeft) {
                writeEmptyElement(writer, "bidi");
            } else {
                writeOffElement(writer, "bidi");
            }
        }

        // An unset spacing inherits; compact paragraphs (lists, cells, headers/footers) state an explicit 0 so the
        // built-in 6 pt after does not apply.
        boolean writeBefore = style.spaceBefore() != null && (inheritedBase == null || !style.spaceBefore().equals(inheritedBase.spaceBefore()));
        boolean writeAfter = compact || (style.spaceAfter() != null && (inheritedBase == null || !style.spaceAfter().equals(inheritedBase.spaceAfter())));
        boolean writeLine = style.lineSpacing() != null && overrides(style.lineSpacing(), inheritedBase != null ? inheritedBase.lineSpacing() : null);
        if (writeBefore || writeAfter || writeLine) {
            writer.writeStartElement("w", "spacing", W);
            if (writeBefore) {
                writeWAttribute(writer, "before", twips(style.spaceBefore() != null ? style.spaceBefore() : Length.ZERO));
            }

            if (writeAfter) {
                writeWAttribute(writer, "after", twips(style.spaceAfter() != null ? style.spaceAfter() : Length.ZERO));
            }

            LineSpacing lineSpacing = style.lineSpacing();
            if (writeLine && lineSpacing != null) {
                switch (lineSpacing.rule()) {
                    case MULTIPLE -> {
                        // w:line="0" would mean automatic.
                        writeWAttribute(writer, "line", Math.max(1L, (long) NetMath.roundAwayFromZero(lineSpacing.factor() * 240.0)));
                        writeWAttribute(writer, "lineRule", "auto");
                    }
                    case AT_LEAST -> {
                        writeWAttribute(writer, "line", Math.max(1L, twips(lineSpacing.height())));
                        writeWAttribute(writer, "lineRule", "atLeast");
                    }
                    default -> {
                        writeWAttribute(writer, "line", Math.max(1L, twips(lineSpacing.height())));
                        writeWAttribute(writer, "lineRule", "exact");
                    }
                }
            }
            writer.writeEndElement();
        }

        boolean writeLeft = style.leftIndent() != null && (inheritedBase == null || !style.leftIndent().equals(inheritedBase.leftIndent()));
        boolean writeRight = style.rightIndent() != null && (inheritedBase == null || !style.rightIndent().equals(inheritedBase.rightIndent()));
        boolean writeFirst = style.firstLineIndent() != null && (inheritedBase == null || !style.firstLineIndent().equals(inheritedBase.firstLineIndent()));
        if (writeLeft || writeRight || writeFirst) {
            writer.writeStartElement("w", "ind", W);
            if (writeLeft) {
                writeWAttribute(writer, "left", twips(style.leftIndent()));
            }

            if (writeRight) {
                writeWAttribute(writer, "right", twips(style.rightIndent()));
            }

            if (writeFirst) {
                // The schema has no negative first line: that is what w:hanging is for.
                Length firstLineIndent = style.firstLineIndent();
                writeWAttribute(writer, firstLineIndent.points() < 0 ? "hanging" : "firstLine", Math.abs(twips(firstLineIndent)));
            }
            writer.writeEndElement();
        }

        if (style.alignment() != null && (inheritedBase == null || style.alignment() != inheritedBase.alignment())) {
            writeValElement(writer, "jc", alignmentValue(style.alignment()));
        }

        // The paragraph mark (only in a paragraph: a style's w:pPr has no w:rPr): its own font, else the paragraph's.
        if (markContext != null) {
            RunFormat mark = RunFormat.EMPTY
                    .withFontFamily(style.markFontFamily() != null ? style.markFontFamily()
                            : (overrides(style.fontFamily(), inheritedBase != null ? inheritedBase.fontFamily() : null) ? style.fontFamily() : null))
                    .withFontSize(style.markFontSize() != null ? style.markFontSize()
                            : (overrides(style.fontSize(), inheritedBase != null ? inheritedBase.fontSize() : null) ? style.fontSize() : null))
                    .withBold(style.markBold());
            if (!mark.isEmpty()) {
                writer.writeStartElement("w", "rPr", W);
                writeRunFormat(writer, mark, markContext.xmlBehavior, markContext.handler);
                writer.writeEndElement();
            }
        }

        writer.writeEndElement();
    }

    /** C# {@code inherited is not T typed || !Equals(value, typed)}: true when nothing is inherited or the value differs. */
    private static boolean overrides(Object value, Object inherited) {
        return inherited == null || !Objects.equals(value, inherited);
    }

    private static Boolean inheritedOr(Boolean inherited, boolean fallback) {
        return inherited != null ? inherited : fallback;
    }

    /**
     * Clears the inherited tab stops that the explicit set no longer contains, so a partial or empty set does not leave
     * inherited positions behind (ADR-0018).
     */
    private static void clearInheritedTabStops(XmlWriter writer, List<TabStop> tabStops, List<TabStop> inherited) {
        if (inherited == null) {
            return;
        }

        for (TabStop tab : inherited) {
            if (containsTabStopAt(tabStops, tab.position())) {
                continue;
            }

            writer.writeStartElement("w", "tab", W);
            writeWAttribute(writer, "val", "clear");
            writeWAttribute(writer, "pos", twips(tab.position()));
            writer.writeEndElement();
        }
    }

    private static boolean containsTabStopAt(List<TabStop> tabStops, Length position) {
        for (TabStop tab : tabStops) {
            if (tab.position().equals(position)) {
                return true;
            }
        }
        return false;
    }

    private static void writeParagraphBorders(XmlWriter writer, ParagraphBorders borders) {
        writer.writeStartElement("w", "pBdr", W);
        // An empty set is an explicit "no borders": every side is cleared, including inherited sides (ADR-0016).
        boolean clearAll = !hasVisibleBorder(borders);
        writeParagraphBorder(writer, "top", borders.top(), clearAll);
        writeParagraphBorder(writer, "left", borders.left(), clearAll);
        writeParagraphBorder(writer, "bottom", borders.bottom(), clearAll);
        writeParagraphBorder(writer, "right", borders.right(), clearAll);
        writer.writeEndElement();
    }

    private static boolean visible(ParagraphBorder border) {
        return border != null && border.style() != BorderStyle.NONE;
    }

    private static boolean hasVisibleBorder(ParagraphBorders borders) {
        return visible(borders.top()) || visible(borders.left()) || visible(borders.bottom()) || visible(borders.right());
    }

    private static void writeParagraphBorder(XmlWriter writer, String side, ParagraphBorder border, boolean clearAll) {
        if (border == null || border.style() == BorderStyle.NONE) {
            if (clearAll) {
                writer.writeStartElement("w", side, W);
                writeWAttribute(writer, "val", "nil");
                writer.writeEndElement();
            }
            return;
        }

        writer.writeStartElement("w", side, W);
        writeWAttribute(writer, "val", borderValue(border.style()));
        writeWAttribute(writer, "sz", DocxUnits.scaled(border.width().points(), 8));
        writeWAttribute(writer, "space", 0L);
        writeWAttribute(writer, "color", hexColor(border.color()));
        writer.writeEndElement();
    }

    private static void writeParagraphShading(XmlWriter writer, Color color) {
        writer.writeStartElement("w", "shd", W);
        writeWAttribute(writer, "val", "clear");
        writeWAttribute(writer, "color", "auto");
        writeWAttribute(writer, "fill", hexColor(color));
        writer.writeEndElement();
    }

    private static String borderValue(BorderStyle style) {
        return switch (style) {
            case DOUBLE -> "double";
            case DOTTED -> "dotted";
            case DASHED -> "dashed";
            default -> "single";
        };
    }

    private static String tabValue(TabStopAlignment alignment) {
        return switch (alignment) {
            case CENTER -> "center";
            case RIGHT -> "right";
            case DECIMAL -> "decimal";
            default -> "left";
        };
    }

    private static String tabLeaderValue(TabStopLeader leader) {
        return switch (leader) {
            case DOT -> "dot";
            case HYPHEN -> "hyphen";
            case UNDERSCORE -> "underscore";
            default -> "none";
        };
    }


    static void writeInline(XmlWriter writer, Inline inline, DocxWriteContext context) {
        switch (inline) {
            case TextRun textRun -> writeTextRun(writer, textRun, context);
            case Hyperlink hyperlink -> writeHyperlink(writer, hyperlink, context);
            case Bookmark bookmark -> writeBookmark(writer, bookmark, context);
            case BookmarkEnd bookmarkEnd -> writeBookmarkEnd(writer, bookmarkEnd, context);
            case Comment comment -> DocxComments.writeStart(writer, comment, context);
            case CommentEnd commentEnd -> DocxComments.writeEnd(writer, commentEnd, context);
            case TrackedChange trackedChange -> DocxRevisions.writeStart(writer, trackedChange, context);
            case TrackedChangeEnd trackedChangeEnd -> DocxRevisions.writeEnd(writer, trackedChangeEnd, context);
            case Footnote footnote -> writeNoteReference(writer, footnote, context);
            case InlineImage inlineImage -> writeImageBlock(writer, inlineImage.image(), context, true);
            case PageNumberField ignored -> writeField(writer, " PAGE ", null, context);
            case PageCountField ignored -> writeField(writer, " NUMPAGES ", null, context);
            case DateField dateField -> writeField(writer, " " + DatePicture.instruction(dateField) + " ",
                    dateField.value() != null ? DatePicture.format(dateField.value(), dateField.format()) : null, context);
            case DocPropertyField docProperty -> writeField(writer, " DOCPROPERTY " + fieldArgument(docProperty.name()) + " ",
                    context.fields != null ? context.fields.properties().get(docProperty.name()) : null, context);
            case DocVariableField docVariable -> writeField(writer, " DOCVARIABLE " + fieldArgument(docVariable.name()) + " ",
                    context.fields != null ? context.fields.variables().get(docVariable.name()) : null, context);
            case IndexEntry entry -> writeIndexEntry(writer, entry);
            case AlignmentTab alignmentTab -> {
                writer.writeStartElement("w", "r", W);
                writer.writeStartElement("w", "ptab", W);
                writer.writeAttributeString("w", "relativeTo", W, alignmentTab.relativeTo() == AlignmentTabRelativeTo.INDENT ? "indent" : "margin");
                writer.writeAttributeString("w", "alignment", W, switch (alignmentTab.alignment()) {
                    case CENTER -> "center";
                    case RIGHT -> "right";
                    default -> "left";
                });
                writer.writeAttributeString("w", "leader", W, tabLeaderValue(alignmentTab.leader()));
                writer.writeEndElement();
                writer.writeEndElement();
            }
            case PageRefField pageRef -> writeField(writer, " PAGEREF " + context.bookmarkName(pageRef.bookmarkName()) + " \\h ", pageRef.result(), context);
            case Field field -> {
                // A general field code; a field without a cached result is calculated here (AJ02).
                String result = field.result();
                if (result == null && context.fields != null) {
                    result = FieldEvaluator.evaluate(field, context.fields);
                }
                writeField(writer, " " + field.instruction() + " ", result, context);
            }
            default -> { }
        }
    }

    /** A field argument; a name with spaces or quotes needs quoting to stay one argument. */
    private static String fieldArgument(String name) {
        for (int i = 0; i < name.length(); i++) {
            char character = name.charAt(i);
            if (NetChar.isWhiteSpace(character) || character == '"') {
                return "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
            }
        }
        return name;
    }

    /** Writes the start of a bookmark. A bookmark without an explicit end is a zero-width target and closes here (OF-C03). */
    private static void writeBookmark(XmlWriter writer, Bookmark bookmark, DocxWriteContext context) {
        int id = context.nextBookmarkId();
        String idText = Integer.toString(id);
        writer.writeStartElement("w", "bookmarkStart", W);
        writeWAttribute(writer, "id", idText);
        writeWAttribute(writer, "name", context.bookmarkName(bookmark.name()));
        writer.writeEndElement();

        if (context.bookmarkRanges.contains(bookmark.name())) {
            context.openBookmark(bookmark.name(), id);
            if (context.editableRanges.contains(bookmark.name())) {
                writer.writeStartElement("w", "permStart", W);
                writeWAttribute(writer, "id", context.openPermission(bookmark.name()));
                writeWAttribute(writer, "edGrp", "everyone");
                writer.writeEndElement();
            }
            return;
        }

        if (context.editableRanges.contains(bookmark.name())) {
            context.handler.report("DOCX: the bookmark '" + bookmark.name() + "' has no end, so it cannot be an editable range.");
        }

        writer.writeStartElement("w", "bookmarkEnd", W);
        writeWAttribute(writer, "id", idText);
        writer.writeEndElement();
    }

    /** Writes the end of a bookmark range. */
    private static void writeBookmarkEnd(XmlWriter writer, BookmarkEnd end, DocxWriteContext context) {
        Integer id = context.bookmarkId(end.name());
        if (id == null) {
            context.handler.report("DOCX: the end of the bookmark '" + end.name() + "' has no start; it is omitted.");
            return;
        }

        writer.writeStartElement("w", "bookmarkEnd", W);
        writeWAttribute(writer, "id", Integer.toString(id));
        writer.writeEndElement();

        String permissionId = context.permissionId(end.name());
        if (permissionId != null) {
            writer.writeStartElement("w", "permEnd", W);
            writeWAttribute(writer, "id", permissionId);
            writer.writeEndElement();
        }
    }

    /**
     * DOCX bookmark names start with a letter or an underscore (Word's hidden ones) and contain no spaces; other
     * characters are replaced with an underscore.
     */
    static String docxBookmarkName(String name) {
        StringBuilder builder = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char character = name.charAt(i);
            builder.append(Character.isLetterOrDigit(character) || character == '_' ? character : '_');
        }

        if (builder.length() == 0 || !(Character.isLetter(builder.charAt(0)) || builder.charAt(0) == '_')) {
            builder.insert(0, '_');
        }
        return builder.toString();
    }

    private static void writeNoteReference(XmlWriter writer, Footnote footnote, DocxWriteContext context) {
        if (context.bandName != null) {
            // A band has no note mechanism: the text stays visible at the reference (see NoteScan.text).
            String bandText = NoteScan.text(footnote);
            if (!bandText.isEmpty()) {
                writeTextRun(writer, new TextRun(bandText), context);
            }
            return;
        }

        DocxWriteContext.NoteReference reference = context.noteReference(footnote);
        if (reference == null) {
            context.handler.report("DOCX: a note reference without an assigned ID is omitted.");
            return;
        }

        boolean isEndnote = reference.kind() == NoteKind.ENDNOTE;
        writer.writeStartElement("w", "r", W);
        writer.writeStartElement("w", "rPr", W);
        writer.writeStartElement("w", "rStyle", W);
        writeWAttribute(writer, "val", isEndnote ? "EndnoteReference" : "FootnoteReference");
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeStartElement("w", isEndnote ? "endnoteReference" : "footnoteReference", W);
        writeWAttribute(writer, "id", Integer.toString(reference.id()));
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeNotes(XmlWriter writer, List<DocxWriteContext.NumberedNote> notes, boolean isEndnote, DocxWriteContext context,
            NoteTargets targets) {
        Map<String, String> bodyHyperlinks = context.hyperlinkRelationships;
        Map<ImageBlock, String> bodyImages = context.imageRelationships;
        context.hyperlinkRelationships = targets.hyperlinks();
        context.imageRelationships = targets.images();
        String root = isEndnote ? "endnotes" : "footnotes";
        String element = isEndnote ? "endnote" : "footnote";
        writer.writeStartElement("w", root, W);
        DocxConstants.writeCompatibilityNamespaces(writer);

        writeNoteSeparator(writer, element, "separator", -1);
        writeNoteSeparator(writer, element, "continuationSeparator", 0);

        for (DocxWriteContext.NumberedNote note : notes) {
            writer.writeStartElement("w", element, W);
            writeWAttribute(writer, "id", Integer.toString(note.id()));
            writeNoteBlocks(writer, note.note(), isEndnote, context);
            writer.writeEndElement();
        }

        writer.writeEndElement();
        context.hyperlinkRelationships = bodyHyperlinks;
        context.imageRelationships = bodyImages;
    }

    private static void writeNoteSeparator(XmlWriter writer, String element, String type, int id) {
        writer.writeStartElement("w", element, W);
        writeWAttribute(writer, "type", type);
        writeWAttribute(writer, "id", Integer.toString(id));
        writer.writeStartElement("w", "p", W);
        writer.writeStartElement("w", "r", W);
        writer.writeStartElement("w", type, W);
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeNoteBlocks(XmlWriter writer, Footnote note, boolean isEndnote, DocxWriteContext context) {
        boolean first = true;
        boolean wroteAny = false;
        for (Block block : note.blocks()) {
            switch (block) {
                case Paragraph paragraph -> {
                    writeNoteParagraph(writer, paragraph.inlines(), first, isEndnote, context);
                    first = false;
                    wroteAny = true;
                }
                case Heading heading -> {
                    writeNoteParagraph(writer, heading.inlines(), first, isEndnote, context);
                    first = false;
                    wroteAny = true;
                }
                default -> context.handler.report("DOCX: " + block.getClass().getSimpleName() + " in a note is not rendered.");
            }
        }

        if (!wroteAny) {
            writeNoteParagraph(writer, List.of(), first, isEndnote, context);
        }
    }

    private static void writeNoteParagraph(XmlWriter writer, List<Inline> inlines, boolean first, boolean isEndnote, DocxWriteContext context) {
        writer.writeStartElement("w", "p", W);
        writer.writeStartElement("w", "pPr", W);
        writer.writeStartElement("w", "pStyle", W);
        writeWAttribute(writer, "val", isEndnote ? "EndnoteText" : "FootnoteText");
        writer.writeEndElement();
        writer.writeEndElement();

        if (first) {
            writer.writeStartElement("w", "r", W);
            writer.writeStartElement("w", "rPr", W);
            writer.writeStartElement("w", "rStyle", W);
            writeWAttribute(writer, "val", isEndnote ? "EndnoteReference" : "FootnoteReference");
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeStartElement("w", isEndnote ? "endnoteRef" : "footnoteRef", W);
            writer.writeEndElement();
            writer.writeEndElement();
        }

        ParagraphStyle previousNoteParagraph = context.paragraph;
        context.paragraph = null;
        for (Inline inline : inlines) {
            writeInline(writer, inline, context);
        }

        context.paragraph = previousNoteParagraph;
        writer.writeEndElement();
    }

    private static boolean isInternalTarget(String target) {
        return target.startsWith("#") && target.length() > 1;
    }

    private static void writeHyperlink(XmlWriter writer, Hyperlink hyperlink, DocxWriteContext context) {
        // A tracked change cannot run across the hyperlink element: it is closed before and opened inside (ADR-0027).
        if (isInternalTarget(hyperlink.target())) {
            DocxRevisions.suspend(writer, context);
            writer.writeStartElement("w", "hyperlink", W);
            writer.writeAttributeString("w", "anchor", W, context.bookmarkName(hyperlink.target().substring(1)));
            DocxRevisions.resume(writer, context);
            for (Inline inline : hyperlink.inlines()) {
                writeInline(writer, inline, context);
            }

            DocxRevisions.suspend(writer, context);
            writer.writeEndElement();
            DocxRevisions.resume(writer, context);
            return;
        }

        String relationshipId = context.hyperlinkRelationships.get(hyperlink.target());
        boolean linked = relationshipId != null;
        if (linked) {
            DocxRevisions.suspend(writer, context);
            writer.writeStartElement("w", "hyperlink", W);
            writer.writeAttributeString("r", "id", DocxConstants.RELATIONSHIPS, relationshipId);
            DocxRevisions.resume(writer, context);
        } else {
            context.handler.report("DOCX: hyperlink is not linked (body only).");
        }

        for (Inline inline : hyperlink.inlines()) {
            writeInline(writer, inline, context);
        }

        if (linked) {
            DocxRevisions.suspend(writer, context);
            writer.writeEndElement();
            DocxRevisions.resume(writer, context);
        }
    }

    private static void writeTextRun(XmlWriter writer, TextRun textRun, DocxWriteContext context) {
        writer.writeStartElement("w", "r", W);
        writeRunProperties(writer, textRun, context);
        writeText(writer, textRun.text(), context.xmlBehavior, DocxRevisions.inDeletion(context));
        writer.writeEndElement();
    }

    /** Writes the run: the character style stays a reference, the rest is the formatting the run shows next to what it inherits (ADR-0010). */
    private static void writeRunProperties(XmlWriter writer, TextRun run, DocxWriteContext context) {
        // The common case: neither the run nor its paragraph style formats anything.
        if (run.characterStyleName() == null && !RunFormat.hasFormatting(run)
                && (context.paragraph == null || !RunFormat.hasFormatting(context.paragraph))) {
            return;
        }

        CharacterStyle characterStyle = RunFormatResolver.find(context.characterStyles, run.characterStyleName());
        RunFormat format = RunFormat.of(RunFormatResolver.resolve(run, context.paragraph, characterStyle)).difference(runBaseOf(context));
        boolean noStyle = run.characterStyleName() == null || run.characterStyleName().isEmpty();
        if (format.isEmpty() && noStyle) {
            return;
        }

        writer.writeStartElement("w", "rPr", W);
        if (!noStyle) {
            writeValElement(writer, "rStyle", DocxStyleNames.id(run.characterStyleName()));
        }

        writeRunFormat(writer, format, context.xmlBehavior, context.handler);
        writer.writeEndElement();
    }

    /**
     * Writes the run formatting (ADR-0010). A property the source does not set stays absent, so the inherited value
     * applies; an explicit off is written as {@code w:val="0"} or {@code w:u w:val="none"}.
     */
    static void writeRunFormat(XmlWriter writer, RunFormat format, InvalidXmlCharacterBehavior xmlBehavior, UnsupportedFeatureHandler handler) {
        if (format.fontFamily() != null || format.eastAsianFontFamily() != null) {
            writeFonts(writer,
                    format.fontFamily() != null ? XmlText.clean(FontFamilies.resolve(format.fontFamily()).name(), xmlBehavior) : null,
                    format.eastAsianFontFamily() != null ? XmlText.clean(format.eastAsianFontFamily(), xmlBehavior) : null);
        }

        writeToggle(writer, "b", format.bold());
        writeToggle(writer, "i", format.italic());
        writeToggle(writer, "caps", format.allCaps());
        writeToggle(writer, "smallCaps", format.smallCaps());

        if (format.strikethrough() != null) {
            switch (format.strikethrough()) {
                case SINGLE -> writeEmptyElement(writer, "strike");
                case DOUBLE -> writeEmptyElement(writer, "dstrike");
                case NONE -> {
                    writeOffElement(writer, "strike");
                    writeOffElement(writer, "dstrike");
                }
            }
        }

        TextEffects effects = format.effects();
        if (effects != null) {
            // CT_RPr: outline, shadow, emboss, imprint follow the strikethrough.
            writeToggle(writer, "outline", effects.has(TextEffects.OUTLINE));
            writeToggle(writer, "shadow", effects.has(TextEffects.SHADOW));
            writeToggle(writer, "emboss", effects.has(TextEffects.EMBOSS));
            writeToggle(writer, "imprint", effects.has(TextEffects.ENGRAVE));
        }

        writeToggle(writer, "vanish", format.hidden());

        if (format.color() != null) {
            writeValElement(writer, "color", hexColor(format.color()));
        }

        if (format.characterSpacing() != null && format.characterSpacing().points() != 0) {
            writeValElement(writer, "spacing", Long.toString(twips(format.characterSpacing())));
        }

        Double scaling = format.horizontalScaling();
        if (scaling != null && Math.abs(scaling - 100) > 1e-9) {
            writeValElement(writer, "w", Long.toString((long) NetMath.roundAwayFromZero(scaling)));
        }

        if (format.kerning() != null) {
            // 0 means "kerning from every font size"; ODT's boolean enables kerning that way.
            writeValElement(writer, "kern", Long.toString(halfPoints(format.kerning())));
        }

        if (format.position() != null) {
            writeValElement(writer, "position", Long.toString(halfPoints(format.position())));
        }

        if (format.fontSize() != null) {
            String size = Long.toString(halfPoints(format.fontSize()));
            writeValElement(writer, "sz", size);
            writeValElement(writer, "szCs", size);
        }

        // Word's marker knows 16 colours; any other highlight falls back to shading below.
        String highlightName = format.highlight() != null ? DocxHighlight.nameOf(format.highlight()) : null;
        if (highlightName != null) {
            writeValElement(writer, "highlight", highlightName);
        }

        TextUnderlineStyle underline = format.effectiveUnderline();
        if (underline != null) {
            writer.writeStartElement("w", "u", W);
            writeWAttribute(writer, "val", underlineValue(underline));
            if (format.underlineColor() != null) {
                writeWAttribute(writer, "color", hexColor(format.underlineColor()));
            }
            writer.writeEndElement();
        }

        if (format.border() != null) {
            writeParagraphBorder(writer, "bdr", format.border(), false);
        }

        Color background = format.background();
        Color unnamed = format.highlight();
        if (unnamed != null && highlightName == null) {
            if (handler != null) {
                handler.reportOnce(background == null
                        ? "DOCX: the highlight colour " + hexColor(unnamed) + " is not one of Word's 16 marker colours; it is written as shading."
                        : "DOCX: the highlight colour " + hexColor(unnamed) + " is not one of Word's 16 marker colours and the run has a background; the highlight is omitted.");
            }
            if (background == null) {
                background = unnamed;
            }
        }

        if (background != null) {
            writer.writeStartElement("w", "shd", W);
            writeWAttribute(writer, "val", "clear");
            writeWAttribute(writer, "color", "auto");
            writeWAttribute(writer, "fill", hexColor(background));
            writer.writeEndElement();
        }

        if (format.position() == null && format.baseline() != null) {
            writeValElement(writer, "vertAlign", switch (format.baseline()) {
                case SUPERSCRIPT -> "superscript";
                case SUBSCRIPT -> "subscript";
                default -> "baseline";
            });
        }
    }

    /**
     * Writes a toggle: nothing when it is not set, {@code <w:name/>} when it is on and {@code <w:name w:val="0"/>} when
     * an inherited toggle is switched off.
     */
    private static void writeToggle(XmlWriter writer, String name, Boolean value) {
        if (Boolean.TRUE.equals(value)) {
            writeEmptyElement(writer, name);
        } else if (Boolean.FALSE.equals(value)) {
            writeOffElement(writer, name);
        }
    }

    /** Writes an explicit "off" of a boolean run property. */
    private static void writeOffElement(XmlWriter writer, String name) {
        writer.writeStartElement("w", name, W);
        writeWAttribute(writer, "val", "0");
        writer.writeEndElement();
    }

    private static String underlineValue(TextUnderlineStyle style) {
        return switch (style) {
            case NONE -> "none";
            case DOUBLE -> "double";
            case DOTTED -> "dotted";
            case DASHED -> "dash";
            case WAVE -> "wave";
            default -> "single";
        };
    }

    @SuppressWarnings("try") // the scope only restores the spacing rule on close
    private static void writeHeaderFooter(XmlWriter writer, HeaderFooter content, boolean isHeader, long availableWidth,
            Map<ImageBlock, String> imageRelationships, Map<String, String> hyperlinkRelationships, DocxWriteContext context,
            Map<Block, XElement> preservedBlocks) {
        writer.writeStartElement("w", isHeader ? "hdr" : "ftr", W);
        DocxConstants.writeCompatibilityNamespaces(writer);

        // images reference the media via the relationships of their own part; page breaks are reported.
        Map<ImageBlock, String> bodyImages = context.imageRelationships;
        Map<String, String> bodyHyperlinks = context.hyperlinkRelationships;
        context.bandName = isHeader ? "header" : "footer";
        context.imageRelationships = imageRelationships;
        context.hyperlinkRelationships = hyperlinkRelationships;
        try (ParagraphSpacing.Scope spacing = context.spacing.enterCompact()) {
            for (Block block : content.blocks()) {
                // OF-B08: a band block the model still holds as the reader's instance is re-emitted as its source XML.
                XElement source = preservedBlocks != null ? preservedBlocks.get(block) : null;
                if (source != null) {
                    source.writeTo(writer);
                } else {
                    writeBlock(writer, block, availableWidth, context);
                }
            }
        }

        context.bandName = null;
        context.imageRelationships = bodyImages;
        context.hyperlinkRelationships = bodyHyperlinks;

        // ECMA-376 requires that a header/footer ends with a paragraph; otherwise Word reports a repair.
        if (!ClosingParagraph.endsWithParagraph(content.blocks(), true)) {
            writer.writeStartElement("w", "p", W);
            if (!content.blocks().isEmpty()) {
                // The paragraph exists only for the schema: without height it adds nothing under a table, as in the PDF.
                writer.writeStartElement("w", "pPr", W);
                writeClosingSpacing(writer);
                writer.writeEndElement();
            }
            writer.writeEndElement();
        }

        writer.writeEndElement();
    }

    /** The spacing of {@link ClosingParagraph}: no space before or after, a line of one twip. */
    private static void writeClosingSpacing(XmlWriter writer) {
        writer.writeStartElement("w", "spacing", W);
        writeWAttribute(writer, "before", 0L);
        writeWAttribute(writer, "after", 0L);
        writeWAttribute(writer, "line", ClosingParagraph.LINE_TWIPS);
        writeWAttribute(writer, "lineRule", "exact");
        writer.writeEndElement();
    }

    /** An empty run: a field takes the run formatting of its paragraph, as a text run without its own does. */
    private static final TextRun FIELD_RUN = new TextRun("");

    private static void writeField(XmlWriter writer, String instruction, String result, DocxWriteContext context) {
        InvalidXmlCharacterBehavior xmlBehavior = context.xmlBehavior;
        writer.writeStartElement("w", "r", W);
        writeRunProperties(writer, FIELD_RUN, context);
        writeFieldChar(writer, "begin");
        writer.writeEndElement();

        writer.writeStartElement("w", "r", W);
        writeRunProperties(writer, FIELD_RUN, context);
        writer.writeStartElement("w", "instrText", W);
        writer.writeAttributeString("xml", "space", null, "preserve");
        writer.writeString(instruction);
        writer.writeEndElement();
        writer.writeEndElement();

        if (result != null) {
            writer.writeStartElement("w", "r", W);
            writeRunProperties(writer, FIELD_RUN, context);
            writeFieldChar(writer, "separate");
            writer.writeEndElement();

            writer.writeStartElement("w", "r", W);
            writeRunProperties(writer, FIELD_RUN, context);
            writeText(writer, result, xmlBehavior, false);
            writer.writeEndElement();
        }

        writer.writeStartElement("w", "r", W);
        writeRunProperties(writer, FIELD_RUN, context);
        writeFieldChar(writer, "end");
        writer.writeEndElement();
    }

    private static void writeFieldChar(XmlWriter writer, String type) {
        writer.writeStartElement("w", "fldChar", W);
        writeWAttribute(writer, "fldCharType", type);
        writer.writeEndElement();
    }

    private static void writeEmptyElement(XmlWriter writer, String localName) {
        writer.writeStartElement("w", localName, W);
        writer.writeEndElement();
    }

    static String hexColor(Color color) {
        return trimStart(color.toString(), '#');
    }

    /** Writes run text; line breaks and tabs become {@code w:br} and {@code w:tab}, which {@code w:t} cannot carry. */
    static void writeText(XmlWriter writer, String text, InvalidXmlCharacterBehavior xmlBehavior, boolean deleted) {
        text = XmlText.clean(text, xmlBehavior);
        int start = 0;
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            if (c != '\t' && c != '\n' && c != '\r') {
                continue;
            }

            if (index > start) {
                writeTextElement(writer, text.substring(start, index), deleted);
            }

            writer.writeStartElement("w", c == '\t' ? "tab" : "br", W);
            writer.writeEndElement();
            index += c == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n' ? 1 : 0;
            start = index + 1;
        }

        if (start < text.length() || text.isEmpty()) {
            writeTextElement(writer, text.substring(start), deleted);
        }
    }

    private static void writeTextElement(XmlWriter writer, String text, boolean deleted) {
        // Deleted text is w:delText (ADR-0027).
        writer.writeStartElement("w", deleted ? "delText" : "t", W);
        if (needsSpacePreservation(text)) {
            writer.writeAttributeString("xml", "space", null, "preserve");
        }
        writer.writeString(text);
        writer.writeEndElement();
    }

    private static boolean needsSpacePreservation(String text) {
        if (text.isEmpty()) {
            return false;
        }

        if (NetChar.isWhiteSpace(text.charAt(0)) || NetChar.isWhiteSpace(text.charAt(text.length() - 1))) {
            return true;
        }

        for (int i = 1; i < text.length(); i++) {
            if (NetChar.isWhiteSpace(text.charAt(i)) && NetChar.isWhiteSpace(text.charAt(i - 1))) {
                return true;
            }
        }

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\t' || c == '\n' || c == '\r') {
                return true;
            }
        }
        return false;
    }

    private static String alignmentValue(TextAlignment alignment) {
        return switch (alignment) {
            case CENTER -> "center";
            case RIGHT -> "right";
            case JUSTIFY -> "both";
            default -> "left";
        };
    }

    private static void writeSectionProperties(XmlWriter writer, Section section, int sectionIndex, Map<BandKey, HeaderFooterResource> headerFooters) {
        boolean landscape = section.orientation() == PageOrientation.LANDSCAPE;
        Length width = landscape ? section.pageSize().height() : section.pageSize().width();
        Length height = landscape ? section.pageSize().width() : section.pageSize().height();

        writer.writeStartElement("w", "sectPr", W);

        // The order follows the schema (CT_SectPr): the header and footer references come first, then w:type,
        // w:pgSz, w:pgMar, w:pgBorders, w:lnNumType, w:pgNumType, w:cols and finally w:titlePg.
        writeHeaderFooterReference(writer, headerFooters, sectionIndex, DocxBand.HEADER, "headerReference");
        writeHeaderFooterReference(writer, headerFooters, sectionIndex, DocxBand.HEADER_FIRST, "headerReference");
        writeHeaderFooterReference(writer, headerFooters, sectionIndex, DocxBand.HEADER_EVEN, "headerReference");
        writeHeaderFooterReference(writer, headerFooters, sectionIndex, DocxBand.FOOTER, "footerReference");
        writeHeaderFooterReference(writer, headerFooters, sectionIndex, DocxBand.FOOTER_FIRST, "footerReference");
        writeHeaderFooterReference(writer, headerFooters, sectionIndex, DocxBand.FOOTER_EVEN, "footerReference");

        // The section break type (schema order: before pgSz).
        if (section.startType() != SectionStartType.NEXT_PAGE) {
            writer.writeStartElement("w", "type", W);
            writeWAttribute(writer, "val", switch (section.startType()) {
                case CONTINUOUS -> "continuous";
                case ODD_PAGE -> "oddPage";
                case EVEN_PAGE -> "evenPage";
                default -> "nextPage";
            });
            writer.writeEndElement();
        }

        writer.writeStartElement("w", "pgSz", W);
        writeWAttribute(writer, "w", twips(width));
        writeWAttribute(writer, "h", twips(height));
        if (landscape) {
            writeWAttribute(writer, "orient", "landscape");
        }
        writer.writeEndElement();

        writer.writeStartElement("w", "pgMar", W);
        writeWAttribute(writer, "top", twips(section.margins().top()));
        writeWAttribute(writer, "right", twips(section.margins().right()));
        writeWAttribute(writer, "bottom", twips(section.margins().bottom()));
        writeWAttribute(writer, "left", twips(section.margins().left()));
        writeWAttribute(writer, "header", twips(section.headerDistance() != null ? section.headerDistance() : Typography.HEADER_FOOTER_DISTANCE));
        writeWAttribute(writer, "footer", twips(section.footerDistance() != null ? section.footerDistance() : Typography.HEADER_FOOTER_DISTANCE));
        writeWAttribute(writer, "gutter", 0L);
        writer.writeEndElement();

        // The page border (schema order: after pgMar, before lnNumType).
        PageBorders pageBorders = section.pageBorders();
        if (pageBorders != null && !pageBorders.isEmpty()) {
            writer.writeStartElement("w", "pgBorders", W);
            writeWAttribute(writer, "offsetFrom", "text");
            long space = Math.clamp((long) NetMath.roundAwayFromZero((pageBorders.offset() != null ? pageBorders.offset() : Length.fromPoints(24)).points()), 0, 31);
            writePageBorderSide(writer, "top", pageBorders.top(), space);
            writePageBorderSide(writer, "left", pageBorders.left(), space);
            writePageBorderSide(writer, "bottom", pageBorders.bottom(), space);
            writePageBorderSide(writer, "right", pageBorders.right(), space);
            writer.writeEndElement();
        }

        // The order of the elements follows the schema (CT_SectPr): lnNumType comes before pgNumType and cols.
        LineNumbering lineNumbering = section.lineNumbering();
        if (lineNumbering != null) {
            writer.writeStartElement("w", "lnNumType", W);
            writeWAttribute(writer, "countBy", Integer.toString(lineNumbering.countBy()));
            writeWAttribute(writer, "start", Integer.toString(lineNumbering.start()));
            writeWAttribute(writer, "distance", Long.toString(twips(lineNumbering.distance())));
            writeWAttribute(writer, "restart", switch (lineNumbering.restart()) {
                case CONTINUOUS -> "continuous";
                case NEW_SECTION -> "newSection";
                default -> "newPage";
            });
            writer.writeEndElement();
        }

        if (section.pageNumberStart() != null || section.pageNumberFormat() != null) {
            writer.writeStartElement("w", "pgNumType", W);
            if (section.pageNumberFormat() != null) {
                writeWAttribute(writer, "fmt", numberFormatName(section.pageNumberFormat()));
            }
            if (section.pageNumberStart() != null) {
                writeWAttribute(writer, "start", Integer.toString(section.pageNumberStart()));
            }
            writer.writeEndElement();
        }

        if (section.textColumns() != null && section.textColumns() > 1) {
            writer.writeStartElement("w", "cols", W);
            writeWAttribute(writer, "num", (long) section.textColumns());
            writer.writeEndElement();
        }

        // The title page (schema order: after w:cols).
        if (section.firstHeader() != null || section.firstFooter() != null) {
            writeEmptyElement(writer, "titlePg");
        }

        writer.writeEndElement();
    }

    private static void writeHeaderFooterReference(XmlWriter writer, Map<BandKey, HeaderFooterResource> headerFooters, int sectionIndex,
            DocxBand band, String elementName) {
        HeaderFooterResource resource = headerFooters.get(new BandKey(sectionIndex, band));
        if (resource == null) {
            return;
        }

        writer.writeStartElement("w", elementName, W);
        writeWAttribute(writer, "type", bandType(band));
        writer.writeAttributeString("r", "id", DocxConstants.RELATIONSHIPS, resource.relationshipId());
        writer.writeEndElement();
    }

    private static String bandType(DocxBand band) {
        return switch (band) {
            case HEADER_FIRST, FOOTER_FIRST -> "first";
            case HEADER_EVEN, FOOTER_EVEN -> "even";
            default -> "default";
        };
    }

    /**
     * Writes one abstractNum and one num per used definition. ECMA-376 requires all abstractNum before the num
     * elements. The ids start above the source maxima when a source numbering is preserved (AF08).
     */
    private static void writeNumbering(XmlWriter writer, List<DocxWriteContext.UsedNumbering> definitions, int abstractNumBase) {
        writer.writeStartElement("w", "numbering", W);

        for (int index = 0; index < definitions.size(); index++) {
            writeAbstractNum(writer, abstractNumBase + index, definitions.get(index).definition());
        }

        for (int index = 0; index < definitions.size(); index++) {
            writeNum(writer, definitions.get(index).numId(), abstractNumBase + index);
        }

        writer.writeEndElement();
    }

    /**
     * Writes {@code numbering.xml}. If a source numbering part exists (AF08), its definitions are adopted and the
     * generated definitions are appended in schema order: all {@code w:abstractNum} before all {@code w:num}.
     */
    private static void writeNumberingPart(OpcPackageWriter opc, List<DocxWriteContext.UsedNumbering> definitions, int abstractNumBase, XElement source) {
        if (source == null) {
            opc.writeXmlPart(DocxConstants.NUMBERING_PART, writer -> writeNumbering(writer, definitions, abstractNumBase));
            return;
        }

        XElement generated = render(writer -> writeNumbering(writer, definitions, abstractNumBase));
        XElement merged = new XElement(source);

        List<XElement> abstractNums = merged.elements(w("abstractNum"));
        XElement anchor = abstractNums.isEmpty() ? null : abstractNums.get(abstractNums.size() - 1);
        for (XElement abstractNum : new ArrayList<>(generated.elements(w("abstractNum")))) {
            abstractNum.remove();
            if (anchor == null) {
                merged.addFirst(abstractNum);
            } else {
                anchor.addAfterSelf(abstractNum);
            }
            anchor = abstractNum;
        }

        // CT_Numbering ends with w:numIdMacAtCleanup (Word writes it): the new w:num go after the last one, before it.
        List<XElement> nums = merged.elements(w("num"));
        XElement lastNum = nums.isEmpty() ? null : nums.get(nums.size() - 1);
        for (XElement num : new ArrayList<>(generated.elements(w("num")))) {
            num.remove();
            XElement cleanup = merged.element(w("numIdMacAtCleanup"));
            if (lastNum != null) {
                lastNum.addAfterSelf(num);
            } else if (cleanup != null) {
                cleanup.addBeforeSelf(num);
            } else {
                merged.add(num);
                continue;
            }
            lastNum = num;
        }

        opc.writeXmlPart(DocxConstants.NUMBERING_PART, merged::writeTo);
    }

    private static SourceNumbering readSourceNumbering(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }

        ZipReader source;
        try {
            source = new ZipReader(bytes);
        } catch (IOException e) {
            return null;
        }
        ZipReader.Entry entry = source.entry(DocxConstants.NUMBERING_PART);
        if (source.entry(DocxConstants.DOCUMENT_PART) == null || entry == null) {
            return null;
        }

        XElement root = ReaderGuard.loadXml(readEntry(entry)).root();
        if (root == null) {
            return null;
        }

        int maxNumId = 0;
        for (XElement element : root.elements(w("num"))) {
            maxNumId = Math.max(maxNumId, sourceId(element.attributeValue(w("numId"))));
        }
        int maxAbstractNumId = 0;
        for (XElement element : root.elements(w("abstractNum"))) {
            maxAbstractNumId = Math.max(maxAbstractNumId, sourceId(element.attributeValue(w("abstractNumId"))));
        }
        return new SourceNumbering(root, maxNumId, maxAbstractNumId);
    }

    /** An id of a source part; one that is not a number cannot collide with a generated id. */
    private static int sourceId(String value) {
        Integer id = NetFormat.tryParseInt(value);
        return id != null ? id : 0;
    }

    private record SourceNumbering(XElement root, int maxNumId, int maxAbstractNumId) {}

    static void writeAbstractNum(XmlWriter writer, int abstractNumId, NumberingDefinition definition) {
        writer.writeStartElement("w", "abstractNum", W);
        writeWAttribute(writer, "abstractNumId", Integer.toString(abstractNumId));

        for (int level = 0; level < NumberingDefinition.MAX_LEVELS; level++) {
            NumberingLevel spec = definition.levels().get(level);
            boolean isBullet = spec.kind() == ListKind.BULLET;
            writer.writeStartElement("w", "lvl", W);
            writeWAttribute(writer, "ilvl", Integer.toString(level));
            writeValElement(writer, "start", isBullet ? "1" : Integer.toString(spec.start()));
            writeValElement(writer, "numFmt", isBullet ? "bullet" : numberFormatName(spec.format()));
            if (spec.legalNumbering() && !isBullet) {
                // CT_Lvl: w:isLgl comes before w:suff and w:lvlText.
                writeEmptyElement(writer, "isLgl");
            }

            if (spec.suffix() != ListSuffix.TAB) {
                // CT_Lvl: w:suff comes before w:lvlText.
                writeValElement(writer, "suff", spec.suffix() == ListSuffix.SPACE ? "space" : "nothing");
            }

            writeValElement(writer, "lvlText", spec.label() != null ? spec.label() : isBullet ? ListNumbers.defaultBullet(level) : ListNumbers.defaultPattern(level));
            writeValElement(writer, "lvlJc", "left");

            writer.writeStartElement("w", "pPr", W);
            writer.writeStartElement("w", "ind", W);
            writeWAttribute(writer, "left", (long) NetMath.round(ListIndents.left(spec, level) * 20));
            long firstLine = (long) NetMath.round(ListIndents.firstLine(spec) * 20);
            writeWAttribute(writer, firstLine < 0 ? "hanging" : "firstLine", Math.abs(firstLine));
            writer.writeEndElement();
            writer.writeEndElement();

            // AJ04: the color and the weight of the number (the run properties of the level).
            if (spec.numberColor() != null || spec.numberBold()) {
                writer.writeStartElement("w", "rPr", W);
                if (spec.numberBold()) {
                    writeEmptyElement(writer, "b");
                }

                if (spec.numberColor() != null) {
                    writeValElement(writer, "color", hexColor(spec.numberColor()));
                }
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }

        writer.writeEndElement();
    }

    private static String numberFormatName(ListNumberFormat format) {
        return switch (format) {
            case LOWER_ROMAN -> "lowerRoman";
            case UPPER_ROMAN -> "upperRoman";
            case LOWER_LETTER -> "lowerLetter";
            case UPPER_LETTER -> "upperLetter";
            case DECIMAL_ZERO -> "decimalZero";
            default -> "decimal";
        };
    }

    static void writeNum(XmlWriter writer, int numId, int abstractNumId) {
        writer.writeStartElement("w", "num", W);
        writeWAttribute(writer, "numId", Integer.toString(numId));
        writer.writeStartElement("w", "abstractNumId", W);
        writeWAttribute(writer, "val", Integer.toString(abstractNumId));
        writer.writeEndElement();
        writer.writeEndElement();
    }

    /** An image under {@code word/media}; {@code target} is relative to {@code word/}. */
    private record MediaPart(String partName, String target) {}

    /** Stores each image exactly once under {@code word/media}, even if it appears in the body and in several bands. */
    private static final class MediaRegistry {
        private final OpcPackageWriter opc;
        private final ResourceLimits limits;
        private final Map<ImageBlock, MediaPart> parts = new IdentityHashMap<>();
        private final Map<String, MediaPart> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private final Set<String> sourceNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        private final Map<String, String> sourceByContent = new HashMap<>();
        private int nextIndex;

        MediaRegistry(OpcPackageWriter opc, ResourceLimits limits, byte[] sourcePackage) {
            this.opc = opc;
            this.limits = limits;
            readSourceMedia(sourcePackage);
        }

        /**
         * The media parts of the source. Blocks kept as source XML still point at these names, so an image with the
         * same content reuses its name and any other image avoids them.
         */
        private void readSourceMedia(byte[] bytes) {
            if (bytes == null || bytes.length == 0) {
                return;
            }

            try {
                ZipReader archive = new ZipReader(bytes);
                for (ZipReader.Entry entry : archive.entries()) {
                    if (!startsWithIgnoreCase(entry.fullName(), "word/media/")) {
                        continue;
                    }
                    sourceNames.add(entry.fullName());
                    String ext = extensionOf(entry.fullName());
                    sourceByContent.putIfAbsent(contentKey(TemplatePackage.readEntry(entry), ext.isEmpty() ? "" : "." + ext), entry.fullName());
                }
            } catch (IOException e) {
                // A damaged source has no media to reuse; the names found so far stay reserved.
            }
        }

        private static String contentKey(byte[] data, String extension) {
            try {
                return HexFormat.of().withUpperCase().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data))
                        + extension.toLowerCase(Locale.ROOT);
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        MediaPart getOrAdd(ImageBlock image) {
            Cancellation.check();
            MediaPart existing = parts.get(image);
            if (existing != null) {
                return existing;
            }

            ImageGuard.check(image, limits);
            String extension;
            String contentType;
            switch (image.mediaType()) {
                case SVG -> {
                    extension = "svg";
                    contentType = DocxConstants.SVG_CONTENT_TYPE;
                }
                case PNG -> {
                    extension = "png";
                    contentType = DocxConstants.PNG_CONTENT_TYPE;
                }
                default -> {
                    extension = "jpeg";
                    contentType = DocxConstants.JPEG_CONTENT_TYPE;
                }
            }
            String sourceName = sourceByContent.get(contentKey(image.rawData(), "." + extension));
            if (sourceName != null) {
                MediaPart written = byName.get(sourceName);
                if (written != null) {
                    parts.put(image, written);
                    return written;
                }
                return add(image, sourceName, extension, contentType);
            }

            String name;
            do {
                name = "word/media/image" + (++nextIndex) + "." + extension;
            } while (sourceNames.contains(name));

            return add(image, name, extension, contentType);
        }

        private MediaPart add(ImageBlock image, String name, String extension, String contentType) {
            MediaPart part = new MediaPart(name, name.substring("word/".length()));
            opc.addDefault(extension, contentType);
            opc.addBinaryPart(part.partName(), image.rawData());
            parts.put(image, part);
            byName.put(name, part);
            return part;
        }
    }

    /** A chart part and a relationship for every chart of the body (ADR-0025). */
    private static Map<Chart, String> registerCharts(OpcPackageWriter opc, PortableDocument document, InvalidXmlCharacterBehavior xmlBehavior, int[] next) {
        Map<Chart, String> relationships = new IdentityHashMap<>();
        int number = 0;
        for (Section section : document.sections()) {
            for (Chart chart : BlockScan.enumerate(Chart.class, section.blocks())) {
                number++;
                String partName = "word/charts/chart" + number + ".xml";
                opc.addOverride("/" + partName, DocxCharts.CHART_CONTENT_TYPE);
                String relationshipId = "rId" + next[0]++;
                opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship(relationshipId, DocxCharts.CHART_RELATIONSHIP, "charts/chart" + number + ".xml"));
                relationships.put(chart, relationshipId);
                opc.writeXmlPart(partName, writer -> DocxCharts.writePart(writer, chart, xmlBehavior));
            }
        }
        return relationships;
    }

    private static Map<ImageBlock, String> registerImages(OpcPackageWriter opc, PortableDocument document, MediaRegistry media, int[] next) {
        next[0] = 4; // rId1 = styles, rId2 = numbering, rId3 = settings
        List<ImageBlock> images = new ArrayList<>();
        for (Section section : document.sections()) {
            images.addAll(enumerateImages(section.blocks()));
        }
        return registerImageRelationships(opc, DocxConstants.DOCUMENT_PART, images, media, next);
    }

    /** Creates exactly one relationship to its media part for each image of a part. */
    private static Map<ImageBlock, String> registerImageRelationships(OpcPackageWriter opc, String sourcePart, List<ImageBlock> images,
            MediaRegistry media, int[] next) {
        Map<ImageBlock, String> relationships = new IdentityHashMap<>();
        for (ImageBlock image : withRasterFallbacks(images)) {
            if (relationships.containsKey(image)) {
                continue;
            }

            MediaPart part = media.getOrAdd(image);
            String relationshipId = "rId" + next[0]++;
            opc.addRelationship(sourcePart, new OpcRelationship(relationshipId, DocxConstants.IMAGE_RELATIONSHIP, part.target()));
            relationships.put(image, relationshipId);
        }
        return relationships;
    }

    static List<ImageBlock> withRasterFallbacks(List<ImageBlock> images) {
        List<ImageBlock> result = new ArrayList<>();
        for (ImageBlock image : images) {
            result.add(image);
            if (image.rasterFallback() != null) {
                result.add(image.rasterFallback());
            }
        }
        return result;
    }

    record HeaderFooterResource(String partName, String relationshipId, HeaderFooter content, Map<ImageBlock, String> imageRelationships,
            Map<String, String> hyperlinkRelationships, int nextRelationshipIndex) {}

    private static Map<BandKey, HeaderFooterResource> registerHeadersFooters(OpcPackageWriter opc, PortableDocument document, MediaRegistry media, int[] next) {
        Map<BandKey, HeaderFooterResource> resources = new LinkedHashMap<>();
        int[] headerIndex = { 0 };
        int[] footerIndex = { 0 };
        boolean defaultHeaderSeen = false;
        boolean defaultFooterSeen = false;
        HeaderFooter emptyBand = new HeaderFooter(List.of());

        // Word's even-page setting is document-wide: a section without an even band would show nothing on its even
        // pages instead of its default band.
        boolean evenAndOdd = document.sections().stream().anyMatch(section -> section.evenHeader() != null || section.evenFooter() != null);

        for (int sectionIndex = 0; sectionIndex < document.sections().size(); sectionIndex++) {
            Section section = document.sections().get(sectionIndex);

            // A section without a headerReference inherits the previous section's header in Word. If an earlier section
            // has one, this one gets an empty one.
            HeaderFooter header = section.header() != null ? section.header() : (defaultHeaderSeen ? emptyBand : null);
            defaultHeaderSeen |= section.header() != null;
            registerBand(opc, resources, media, sectionIndex, DocxBand.HEADER, "header", header, headerIndex, next);
            registerBand(opc, resources, media, sectionIndex, DocxBand.HEADER_FIRST, "header", section.firstHeader(), headerIndex, next);
            registerBand(opc, resources, media, sectionIndex, DocxBand.HEADER_EVEN, "header",
                    section.evenHeader() != null ? section.evenHeader() : (evenAndOdd ? header : null), headerIndex, next);

            HeaderFooter footer = section.footer() != null ? section.footer() : (defaultFooterSeen ? emptyBand : null);
            defaultFooterSeen |= section.footer() != null;
            registerBand(opc, resources, media, sectionIndex, DocxBand.FOOTER, "footer", footer, footerIndex, next);
            registerBand(opc, resources, media, sectionIndex, DocxBand.FOOTER_FIRST, "footer", section.firstFooter(), footerIndex, next);
            registerBand(opc, resources, media, sectionIndex, DocxBand.FOOTER_EVEN, "footer",
                    section.evenFooter() != null ? section.evenFooter() : (evenAndOdd ? footer : null), footerIndex, next);
        }
        return resources;
    }

    private static void registerBand(OpcPackageWriter opc, Map<BandKey, HeaderFooterResource> resources, MediaRegistry media, int sectionIndex,
            DocxBand band, String elementName, HeaderFooter content, int[] index, int[] next) {
        if (content == null) {
            return;
        }

        index[0]++;
        String partName = "word/" + elementName + index[0] + ".xml";
        opc.addOverride(partName, elementName.equals("header") ? DocxConstants.HEADER_CONTENT_TYPE : DocxConstants.FOOTER_CONTENT_TYPE);
        String relationshipId = "rId" + next[0]++;
        opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship(relationshipId,
                elementName.equals("header") ? DocxConstants.HEADER_RELATIONSHIP : DocxConstants.FOOTER_RELATIONSHIP,
                elementName + index[0] + ".xml"));
        int[] bandNext = { 1 };
        Map<ImageBlock, String> images = registerImageRelationships(opc, partName, enumerateImages(content.blocks()), media, bandNext);
        Map<String, String> hyperlinks = registerHyperlinkRelationships(opc, partName, enumerateHyperlinks(content.blocks()), bandNext);
        resources.put(new BandKey(sectionIndex, band), new HeaderFooterResource(partName, relationshipId, content, images, hyperlinks, bandNext[0]));
    }

    private static Map<String, String> registerHyperlinks(OpcPackageWriter opc, PortableDocument document, int[] next) {
        List<String> targets = new ArrayList<>();
        for (Section section : document.sections()) {
            targets.addAll(enumerateHyperlinks(section.blocks()));
        }
        return registerHyperlinkRelationships(opc, DocxConstants.DOCUMENT_PART, targets, next);
    }

    private record NoteTargets(Map<String, String> hyperlinks, Map<ImageBlock, String> images) {}

    /** The links and images of the notes; the notes part has relationships of its own. */
    private static NoteTargets registerNoteTargets(OpcPackageWriter opc, String partName, List<DocxWriteContext.NumberedNote> notes, MediaRegistry media) {
        int[] next = { 1 };
        List<Block> blocks = new ArrayList<>();
        for (DocxWriteContext.NumberedNote note : notes) {
            blocks.addAll(note.note().blocks());
        }
        Map<String, String> links = registerHyperlinkRelationships(opc, partName, enumerateHyperlinks(blocks), next);
        // Only the images in the text: an image block in a note is not written (writeNoteBlocks reports it).
        blocks.removeIf(block -> !(block instanceof Paragraph || block instanceof Heading));
        return new NoteTargets(links, registerImageRelationships(opc, partName, enumerateImages(blocks), media, next));
    }

    private static Map<String, String> registerHyperlinkRelationships(OpcPackageWriter opc, String partName, List<String> targets, int[] next) {
        Map<String, String> relationships = new HashMap<>();
        for (String target : targets) {
            // "#name" jumps to a bookmark (w:anchor) and needs no relationship.
            if (relationships.containsKey(target) || isInternalTarget(target)) {
                continue;
            }

            String relationshipId = "rId" + next[0]++;
            opc.addRelationship(partName, new OpcRelationship(relationshipId, DocxConstants.HYPERLINK_RELATIONSHIP, target, "External"));
            relationships.put(target, relationshipId);
        }
        return relationships;
    }

    static List<String> enumerateHyperlinks(List<? extends Block> blocks) {
        List<String> result = new ArrayList<>();
        for (Block block : blocks) {
            switch (block) {
                case Paragraph paragraph -> result.addAll(enumerateInlineHyperlinks(paragraph.inlines()));
                case Heading heading -> result.addAll(enumerateInlineHyperlinks(heading.inlines()));
                case ListBlock list -> {
                    for (ListItem item : list.items()) {
                        result.addAll(enumerateHyperlinks(item.blocks()));
                    }
                }
                case TableBlock table -> {
                    for (TableRow row : table.rows()) {
                        for (TableCell cell : row.cells()) {
                            result.addAll(enumerateHyperlinks(cell.blocks()));
                        }
                    }
                }
                case TableOfContents toc when toc.entries() != null -> result.addAll(enumerateHyperlinks(toc.entries()));
                default -> { }
            }
        }
        return result;
    }

    static List<String> enumerateInlineHyperlinks(List<Inline> inlines) {
        List<String> result = new ArrayList<>();
        for (Inline inline : inlines) {
            if (inline instanceof Hyperlink hyperlink) {
                result.add(hyperlink.target());
                result.addAll(enumerateInlineHyperlinks(hyperlink.inlines()));
            }
        }
        return result;
    }

    static List<ImageBlock> enumerateImages(List<? extends Block> blocks) {
        List<ImageBlock> result = new ArrayList<>();
        for (Block block : blocks) {
            switch (block) {
                case ImageBlock image -> result.add(image);
                case Paragraph paragraph -> result.addAll(InlineImage.in(paragraph.inlines()));
                case Heading heading -> result.addAll(InlineImage.in(heading.inlines()));
                case ListBlock list -> {
                    for (ListItem item : list.items()) {
                        result.addAll(enumerateImages(item.blocks()));
                    }
                }
                case TableBlock table -> {
                    for (TableRow row : table.rows()) {
                        for (TableCell cell : row.cells()) {
                            result.addAll(enumerateImages(cell.blocks()));
                        }
                    }
                }
                case DrawingShape shape when shape.content() != null -> result.addAll(enumerateImages(shape.content()));
                case ShapeGroup group -> result.addAll(enumerateImages(group.shapes().stream().map(PlacedShape::shape).toList()));
                default -> { }
            }
        }
        return result;
    }

    private static void writeImageBlock(XmlWriter writer, ImageBlock image, DocxWriteContext context) {
        writeImageBlock(writer, image, context, false);
    }

    private static void writeImageBlock(XmlWriter writer, ImageBlock image, DocxWriteContext context, boolean inLine) {
        // inLine: an InlineImage, written as a run of the paragraph it stands in.
        boolean floating = !inLine && image.wrap() != ImageWrap.NONE;
        boolean isSvg = image.mediaType() == ImageMediaType.SVG;
        if (isSvg && image.rasterFallback() == null) {
            // The SVG is embedded as a media part and referenced through the SVG extension of the picture.
            context.handler.report("DOCX: SVG images are embedded without a raster fallback; Word 2016 or newer shows them, older versions may not.");
        }

        String relationshipId = context.imageRelationships.get(image);
        if (relationshipId == null) {
            // All images of a part are registered in advance; a missing one is a writer error.
            throw new IllegalStateException("DOCX: image without a registered relationship.");
        }

        String fallbackRelationshipId = null;
        if (image.rasterFallback() != null) {
            fallbackRelationshipId = context.imageRelationships.get(image.rasterFallback());
            if (fallbackRelationshipId == null) {
                throw new IllegalStateException("DOCX: SVG raster fallback without a registered relationship.");
            }
        }

        if (!image.takesAnchorLine() && floating) {
            context.handler.report("DOCX: a floating image without an anchor line is written in a paragraph of its own; Word shows that paragraph as an empty line.");
        }

        ImageLayout.Size size = ImageLayout.resolve(image);
        Length width = size.width();
        Length height = size.height();
        int drawingId = context.nextDrawingId();

        if (!inLine) {
            writer.writeStartElement("w", "p", W);
            writer.writeStartElement("w", "pPr", W);
            if (context.listLevel > 0 && image.wrap() == ImageWrap.NONE) {
                // An image in a list item lines up with the text of the item.
                writer.writeStartElement("w", "ind", W);
                writeWAttribute(writer, "left", Math.min(context.listLevel, 9) * 720L);
                writer.writeEndElement();
            }
            writer.writeEndElement();
        }

        writer.writeStartElement("w", "r", W);
        writer.writeStartElement("w", "drawing", W);

        String blip = fallbackRelationshipId != null ? fallbackRelationshipId : relationshipId;
        if (!floating) {
            writer.writeStartElement("wp", "inline", WP);
            writeImageDistances(writer);
            writeImageExtent(writer, width, height);
            writeImageDocPr(writer, image, drawingId, context);
            writeImageGraphic(writer, blip, drawingId, width, height, image.crop(), isSvg ? relationshipId : null);
            writer.writeEndElement();
        } else {
            writer.writeStartElement("wp", "anchor", WP);
            writeImageDistances(writer);
            writer.writeAttributeString("simplePos", "0");
            writer.writeAttributeString("relativeHeight", "251658240");
            writer.writeAttributeString("behindDoc", image.wrap() == ImageWrap.BEHIND ? "1" : "0");
            writer.writeAttributeString("locked", "0");
            writer.writeAttributeString("layoutInCell", "1");
            writer.writeAttributeString("allowOverlap", "1");

            writer.writeStartElement("wp", "simplePos", WP);
            writer.writeAttributeString("x", "0");
            writer.writeAttributeString("y", "0");
            writer.writeEndElement();

            writeImagePositions(writer, FloatPlacement.of(image));
            writeImageExtent(writer, width, height);

            writer.writeStartElement("wp", "effectExtent", WP);
            for (String side : new String[] { "l", "t", "r", "b" }) {
                writer.writeAttributeString(side, "0");
            }
            writer.writeEndElement();

            writeImageWrap(writer, image.wrap());

            writeImageDocPr(writer, image, drawingId, context);
            writeImageGraphic(writer, blip, drawingId, width, height, image.crop(), isSvg ? relationshipId : null);
            writer.writeEndElement();
        }

        writer.writeEndElement();
        writer.writeEndElement();
        if (!inLine) {
            writer.writeEndElement();
        }
    }

    /**
     * Writes the wrap mode of an anchored image (OF-B06). Through wraps tightly, behind and in front need no wrap at
     * all and differ in {@code behindDoc}. Without a contour Word wraps through the bounding box.
     */
    private static void writeImageWrap(XmlWriter writer, ImageWrap wrap) {
        switch (wrap) {
            case SQUARE -> {
                writer.writeStartElement("wp", "wrapSquare", WP);
                writer.writeAttributeString("wrapText", "bothSides");
                writer.writeEndElement();
            }
            case TOP_AND_BOTTOM -> {
                writer.writeStartElement("wp", "wrapTopAndBottom", WP);
                writer.writeEndElement();
            }
            case THROUGH -> {
                writer.writeStartElement("wp", "wrapThrough", WP);
                writer.writeAttributeString("wrapText", "bothSides");
                writer.writeStartElement("wp", "wrapPolygon", WP);
                writer.writeAttributeString("edited", "0");
                int[][] points = { { 0, 0 }, { 21600, 0 }, { 21600, 21600 }, { 0, 21600 }, { 0, 0 } };
                // The polygon closes on its start point: only the first point is wp:start.
                for (int index = 0; index < points.length; index++) {
                    int[] point = points[index];
                    writer.writeStartElement("wp", index == 0 ? "start" : "lineTo", WP);
                    writer.writeAttributeString("x", Integer.toString(point[0]));
                    writer.writeAttributeString("y", Integer.toString(point[1]));
                    writer.writeEndElement();
                }
                writer.writeEndElement();
                writer.writeEndElement();
            }
            default -> {
                // Behind and InFront do not wrap; behindDoc decides the layer.
                writer.writeStartElement("wp", "wrapNone", WP);
                writer.writeEndElement();
            }
        }
    }

    private static void writeImageDistances(XmlWriter writer) {
        for (String distance : new String[] { "distT", "distB", "distL", "distR" }) {
            writer.writeAttributeString(distance, "0");
        }
    }

    private static void writeImageExtent(XmlWriter writer, Length width, Length height) {
        writer.writeStartElement("wp", "extent", WP);
        writer.writeAttributeString("cx", Long.toString(emu(width)));
        writer.writeAttributeString("cy", Long.toString(emu(height)));
        writer.writeEndElement();
    }

    private static void writeImagePositions(XmlWriter writer, FloatPlacement placement) {
        writeImagePosition(writer, "positionH",
                switch (placement.horizontalRelativeTo()) {
                    case PAGE -> "page";
                    case MARGIN -> "margin";
                    case CHARACTER -> "character";
                    default -> "column";
                },
                placement.horizontalAlignment() == null ? null : switch (placement.horizontalAlignment()) {
                    case LEFT -> "left";
                    case CENTER -> "center";
                    case RIGHT -> "right";
                },
                placement.offsetX() != null ? placement.offsetX() : Length.ZERO);
        writeImagePosition(writer, "positionV",
                switch (placement.verticalRelativeTo()) {
                    case PAGE -> "page";
                    case MARGIN -> "margin";
                    case LINE -> "line";
                    default -> "paragraph";
                },
                placement.verticalAlignment() == null ? null : switch (placement.verticalAlignment()) {
                    case TOP -> "top";
                    case CENTER -> "center";
                    case BOTTOM -> "bottom";
                },
                placement.offsetY() != null ? placement.offsetY() : Length.ZERO);
    }

    /** A {@code wp:positionH}/{@code wp:positionV} with an alignment ({@code wp:align}) or an offset ({@code wp:posOffset}). */
    private static void writeImagePosition(XmlWriter writer, String element, String relativeFrom, String align, Length offset) {
        writer.writeStartElement("wp", element, WP);
        writer.writeAttributeString("relativeFrom", relativeFrom);
        if (align != null) {
            writer.writeElementString("wp", "align", WP, align);
        } else {
            writer.writeStartElement("wp", "posOffset", WP);
            writer.writeString(Long.toString(emu(offset)));
            writer.writeEndElement();
        }
        writer.writeEndElement();
    }

    private static void writeImageDocPr(XmlWriter writer, ImageBlock image, int drawingId, DocxWriteContext context) {
        writer.writeStartElement("wp", "docPr", WP);
        writer.writeAttributeString("id", Integer.toString(drawingId));
        writer.writeAttributeString("name", "Image " + drawingId);
        if (image.altText() != null && !image.altText().isEmpty()) {
            writer.writeAttributeString("descr", XmlText.clean(image.altText(), context.xmlBehavior));
        }
        writer.writeEndElement();
    }

    private static final String PIC = DocxConstants.DRAWING_PICTURE_NAMESPACE;

    private static void writeImageGraphic(XmlWriter writer, String relationshipId, int drawingId, Length width, Length height, ImageCrop crop,
            String svgRelationshipId) {
        writer.writeStartElement("a", "graphic", A);
        writer.writeStartElement("a", "graphicData", A);
        writer.writeAttributeString("uri", PIC);

        writer.writeStartElement("pic", "pic", PIC);

        writer.writeStartElement("pic", "nvPicPr", PIC);
        writer.writeStartElement("pic", "cNvPr", PIC);
        writer.writeAttributeString("id", Integer.toString(drawingId));
        writer.writeAttributeString("name", "Image " + drawingId);
        writer.writeEndElement();
        writer.writeStartElement("pic", "cNvPicPr", PIC);
        writer.writeEndElement();
        writer.writeEndElement();

        writer.writeStartElement("pic", "blipFill", PIC);
        writer.writeStartElement("a", "blip", A);
        writer.writeAttributeString("r", "embed", DocxConstants.RELATIONSHIPS, relationshipId);
        if (svgRelationshipId != null) {
            // The SVG part is referenced a second time through the SVG extension; that is how Word 2016 and newer find
            // the vector data.
            writer.writeStartElement("a", "extLst", A);
            writer.writeStartElement("a", "ext", A);
            writer.writeAttributeString("uri", DocxConstants.SVG_DRAWING_EXTENSION_URI);
            writer.writeStartElement("asvg", "svgBlip", DocxConstants.SVG_DRAWING_NAMESPACE);
            writer.writeAttributeString("r", "embed", DocxConstants.RELATIONSHIPS, svgRelationshipId);
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();
        }
        writer.writeEndElement();
        if (crop != null && !crop.isEmpty()) {
            writer.writeStartElement("a", "srcRect", A);
            writer.writeAttributeString("l", cropValue(crop.left()));
            writer.writeAttributeString("t", cropValue(crop.top()));
            writer.writeAttributeString("r", cropValue(crop.right()));
            writer.writeAttributeString("b", cropValue(crop.bottom()));
            writer.writeEndElement();
        }

        writer.writeStartElement("a", "stretch", A);
        writer.writeStartElement("a", "fillRect", A);
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();

        writer.writeStartElement("pic", "spPr", PIC);
        writer.writeStartElement("a", "xfrm", A);
        writer.writeStartElement("a", "off", A);
        writer.writeAttributeString("x", "0");
        writer.writeAttributeString("y", "0");
        writer.writeEndElement();
        writer.writeStartElement("a", "ext", A);
        writer.writeAttributeString("cx", Long.toString(emu(width)));
        writer.writeAttributeString("cy", Long.toString(emu(height)));
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeStartElement("a", "prstGeom", A);
        writer.writeAttributeString("prst", "rect");
        writer.writeStartElement("a", "avLst", A);
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();

        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    static long emu(Length length) {
        return DocxUnits.emu(length.points());
    }

    /** Crop fraction in 1/1000 percent (Office Open XML srcRect). */
    private static String cropValue(double fraction) {
        return Long.toString((long) NetMath.roundAwayFromZero(fraction * 100000.0));
    }

    private static void writeStyles(XmlWriter writer, DocumentDefaults defaults, String language, InvalidXmlCharacterBehavior xmlBehavior,
            List<TableStyle> tableStyles, List<ParagraphStyle> namedStyles, List<CharacterStyle> characterStyles) {
        writer.writeStartElement("w", "styles", W);

        writeDocDefaults(writer, defaults, language, xmlBehavior);

        // A style of the model replaces the built-in one of the same id: an id can exist only once.
        Set<String> ownIds = new HashSet<>();
        for (ParagraphStyle style : namedStyles) {
            if (style.styleName() != null && !style.styleName().isEmpty()) {
                ownIds.add(DocxStyleNames.id(style.styleName()));
            }
        }
        for (CharacterStyle style : characterStyles) {
            ownIds.add(DocxStyleNames.id(style.name()));
        }

        if (!ownIds.contains("Normal")) {
            writer.writeStartElement("w", "style", W);
            writeWAttribute(writer, "type", "paragraph");
            writeWAttribute(writer, "default", "1");
            writeWAttribute(writer, "styleId", "Normal");
            writeStyleName(writer, "Normal");
            writer.writeEndElement();
        }

        for (int level = 1; level <= 6; level++) {
            if (!ownIds.contains("Heading" + level)) {
                writeHeadingStyle(writer, level);
            }
        }

        writeNoteStyles(writer, ownIds);

        for (TableStyle tableStyle : tableStyles) {
            writeTableStyle(writer, tableStyle);
        }

        // (two model names can give one Word id, as LibreOffice's "Text body" and a Word "BodyText": the first is written)
        Set<String> writtenIds = new HashSet<>();
        for (CharacterStyle characterStyle : characterStyles) {
            if (writtenIds.add(DocxStyleNames.id(characterStyle.name()))) {
                writeCharacterStyle(writer, characterStyle, xmlBehavior);
            }
        }

        for (ParagraphStyle namedStyle : namedStyles) {
            String styleName = namedStyle.styleName();
            String id = styleName == null || styleName.isEmpty() ? null : DocxStyleNames.id(styleName);
            if (id == null || !writtenIds.add(id)) {
                continue;
            }

            writer.writeStartElement("w", "style", W);
            writeWAttribute(writer, "type", "paragraph");
            if (id.equals("Normal")) {
                writeWAttribute(writer, "default", "1");
            }

            writeWAttribute(writer, "styleId", id);

            // Word recognizes a heading style by this name, which carries its outline level.
            char last = id.charAt(id.length() - 1);
            writeStyleName(writer, id.length() == 8 && id.startsWith("Heading") && last >= '1' && last <= '6' ? "heading " + last : DocxStyleNames.name(styleName));
            writeStyleLink(writer, namedStyle.linkedStyleName());
            writeParagraphProperties(writer, namedStyle.withStyleName(null), null, false, null, null);
            RunFormat format = RunFormat.of(namedStyle);
            if (!format.isEmpty()) {
                writer.writeStartElement("w", "rPr", W);
                writeRunFormat(writer, format, xmlBehavior, null);
                writer.writeEndElement();
            }
            writer.writeEndElement();
        }

        writer.writeEndElement();
    }

    /** Writes a named character style (a reusable set of run formatting). */
    private static void writeCharacterStyle(XmlWriter writer, CharacterStyle style, InvalidXmlCharacterBehavior xmlBehavior) {
        writer.writeStartElement("w", "style", W);
        writeWAttribute(writer, "type", "character");
        writeWAttribute(writer, "styleId", DocxStyleNames.id(style.name()));
        writeStyleName(writer, DocxStyleNames.name(style.name()));
        writeStyleLink(writer, style.linkedStyleName());

        RunFormat format = RunFormat.of(style);
        if (!format.isEmpty()) {
            writer.writeStartElement("w", "rPr", W);
            writeRunFormat(writer, format, xmlBehavior, null);
            writer.writeEndElement();
        }
        writer.writeEndElement();
    }

    private static void writeTableStyle(XmlWriter writer, TableStyle style) {
        writer.writeStartElement("w", "style", W);
        writeWAttribute(writer, "type", "table");
        writeWAttribute(writer, "styleId", style.name());
        writeStyleName(writer, style.name());

        writer.writeStartElement("w", "tblPr", W);
        writeTableBorders(writer, style.border());
        writeTableCellMargins(writer, "tblCellMar", new TableLayout.Padding(
                style.cellPadding() != null ? style.cellPadding() : Typography.TABLE_CELL_PADDING_HORIZONTAL,
                style.cellPadding() != null ? style.cellPadding() : Typography.TABLE_CELL_PADDING_VERTICAL));
        writer.writeEndElement();

        // The conditional formatting of the areas: the background, the borders and the text.
        writeTableStyleConditional(writer, "firstRow", style.headerBackground(), style.headerRow());
        writeTableStyleConditional(writer, "band1Horz", style.bandBackground(), style.bandRow());
        writeTableStyleConditional(writer, "lastRow", style.lastRowBackground(), style.lastRow());
        writeTableStyleConditional(writer, "firstCol", style.firstColumnBackground(), style.firstColumn());
        writeTableStyleConditional(writer, "lastCol", style.lastColumnBackground(), style.lastColumn());

        writer.writeEndElement();
    }

    private static void writeTableStyleConditional(XmlWriter writer, String type, Color background, TableStyleArea area) {
        if (background == null && area == null) {
            return;
        }

        writer.writeStartElement("w", "tblStylePr", W);
        writeWAttribute(writer, "type", type);

        // The order follows the schema (CT_TblStylePr): w:rPr before w:tcPr.
        if (area != null && (area.bold() != null || area.italic() != null || area.textColor() != null)) {
            writer.writeStartElement("w", "rPr", W);
            if (Boolean.TRUE.equals(area.bold())) {
                writeEmptyElement(writer, "b");
            }

            if (Boolean.TRUE.equals(area.italic())) {
                writeEmptyElement(writer, "i");
            }

            if (area.textColor() != null) {
                writeValElement(writer, "color", hexColor(area.textColor()));
            }
            writer.writeEndElement();
        }

        ParagraphBorder border = area != null ? area.border() : null;
        if (background != null || border != null) {
            writer.writeStartElement("w", "tcPr", W);

            if (border != null) {
                writer.writeStartElement("w", "tcBorders", W);
                writeCellBorder(writer, "top", border);
                writeCellBorder(writer, "left", border);
                writeCellBorder(writer, "bottom", border);
                writeCellBorder(writer, "right", border);
                writer.writeEndElement();
            }

            if (background != null) {
                writer.writeStartElement("w", "shd", W);
                writeWAttribute(writer, "val", "clear");
                writeWAttribute(writer, "color", "auto");
                writeWAttribute(writer, "fill", hexColor(background));
                writer.writeEndElement();
            }
            writer.writeEndElement();
        }

        writer.writeEndElement();
    }

    private static void writeNoteStyles(XmlWriter writer, Set<String> ownIds) {
        for (String id : new String[] { "FootnoteReference", "EndnoteReference" }) {
            if (!ownIds.contains(id)) {
                writeNoteCharacterStyle(writer, id);
            }
        }

        for (String id : new String[] { "FootnoteText", "EndnoteText" }) {
            if (!ownIds.contains(id)) {
                writeNoteParagraphStyle(writer, id);
            }
        }
    }

    private static void writeNoteCharacterStyle(XmlWriter writer, String styleId) {
        writer.writeStartElement("w", "style", W);
        writeWAttribute(writer, "type", "character");
        writeWAttribute(writer, "styleId", styleId);
        writeStyleName(writer, styleId);
        writer.writeStartElement("w", "rPr", W);
        writeValElement(writer, "vertAlign", "superscript");
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeNoteParagraphStyle(XmlWriter writer, String styleId) {
        writer.writeStartElement("w", "style", W);
        writeWAttribute(writer, "type", "paragraph");
        writeWAttribute(writer, "styleId", styleId);
        writeStyleName(writer, styleId);
        writer.writeStartElement("w", "pPr", W);
        writer.writeStartElement("w", "spacing", W);
        writeWAttribute(writer, "after", "0");
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeDocDefaults(XmlWriter writer, DocumentDefaults defaults, String language, InvalidXmlCharacterBehavior xmlBehavior) {
        String size = Long.toString(halfPoints(defaults.fontSize()));

        writer.writeStartElement("w", "docDefaults", W);

        writer.writeStartElement("w", "rPrDefault", W);
        writer.writeStartElement("w", "rPr", W);
        writeFonts(writer, XmlText.clean(FontFamilies.resolve(defaults.fontFamily()).name(), xmlBehavior),
                defaults.eastAsianFontFamily() != null ? XmlText.clean(defaults.eastAsianFontFamily(), xmlBehavior) : null);
        if (!defaults.textColor().equals(Color.BLACK)) {
            writeValElement(writer, "color", hexColor(defaults.textColor()));
        }

        writeValElement(writer, "sz", size);
        writeValElement(writer, "szCs", size);
        if (language != null && !language.isEmpty()) {
            // Q03: language markup at the document level (screen readers, hyphenation).
            writer.writeStartElement("w", "lang", W);
            writeWAttribute(writer, "val", language);
            writeWAttribute(writer, "eastAsia", language);
            writeWAttribute(writer, "bidi", language);
            writer.writeEndElement();
        }
        writer.writeEndElement();
        writer.writeEndElement();

        writer.writeStartElement("w", "pPrDefault", W);
        ParagraphStyle paragraphDefaults = defaults.paragraphStyle().withStyleName(null);
        if (paragraphDefaults.spaceAfter() == null) {
            paragraphDefaults = paragraphDefaults.withSpaceAfter(Typography.PARAGRAPH_SPACE_AFTER);
        }

        if (paragraphDefaults.lineSpacing() == null) {
            paragraphDefaults = paragraphDefaults.withLineSpacing(LineSpacing.multiple(1));
        }

        writeParagraphProperties(writer, paragraphDefaults, null, false, null, null);
        writer.writeEndElement();

        writer.writeEndElement();
    }

    private static void writeHeadingStyle(XmlWriter writer, int level) {
        String size = Long.toString(halfPoints(Typography.headingSize(HeadingLevel.values()[level - 1])));

        writer.writeStartElement("w", "style", W);
        writeWAttribute(writer, "type", "paragraph");
        writeWAttribute(writer, "styleId", "Heading" + level);
        writeStyleName(writer, "heading " + level);

        writer.writeStartElement("w", "basedOn", W);
        writeWAttribute(writer, "val", "Normal");
        writer.writeEndElement();

        writer.writeStartElement("w", "next", W);
        writeWAttribute(writer, "val", "Normal");
        writer.writeEndElement();

        writer.writeStartElement("w", "pPr", W);
        writer.writeStartElement("w", "keepNext", W);
        writer.writeEndElement();
        writer.writeStartElement("w", "spacing", W);
        writeWAttribute(writer, "before", twips(Typography.HEADING_SPACE_BEFORE));
        writeWAttribute(writer, "after", twips(Typography.HEADING_SPACE_AFTER));
        writer.writeEndElement();
        writer.writeStartElement("w", "outlineLvl", W);
        writeWAttribute(writer, "val", Integer.toString(level - 1));
        writer.writeEndElement();
        writer.writeEndElement();

        writer.writeStartElement("w", "rPr", W);
        writer.writeElementString("w", "b", W, "");
        writeValElement(writer, "sz", size);
        writeValElement(writer, "szCs", size);
        writer.writeEndElement();

        writer.writeEndElement();
    }

    private static void writeFonts(XmlWriter writer, String fontFamily, String eastAsian) {
        writer.writeStartElement("w", "rFonts", W);
        if (fontFamily != null) {
            writeWAttribute(writer, "ascii", fontFamily);
            writeWAttribute(writer, "hAnsi", fontFamily);
        }

        if (eastAsian != null) {
            writeWAttribute(writer, "eastAsia", eastAsian);
        }

        if (fontFamily != null) {
            writeWAttribute(writer, "cs", fontFamily);
        }
        writer.writeEndElement();
    }

    private static void writeStyleName(XmlWriter writer, String name) {
        writeValElement(writer, "name", name);
    }

    private static void writeStyleLink(XmlWriter writer, String name) {
        if (name != null && !name.isEmpty()) {
            writeValElement(writer, "link", DocxStyleNames.id(name));
        }
    }

    private static void writeValElement(XmlWriter writer, String localName, String value) {
        writer.writeStartElement("w", localName, W);
        writeWAttribute(writer, "val", value);
        writer.writeEndElement();
    }

    private static final java.time.format.DateTimeFormatter W3CDTF = java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);

    static void writeCoreProperties(XmlWriter writer, DocumentMetadata metadata, InvalidXmlCharacterBehavior xmlBehavior) {
        writer.writeStartElement("cp", "coreProperties", DocxConstants.CORE_PROPERTIES_NAMESPACE);

        writeElementIfPresent(writer, "dc", "title", DocxConstants.DUBLIN_CORE_NAMESPACE, metadata.title(), xmlBehavior);
        writeElementIfPresent(writer, "dc", "creator", DocxConstants.DUBLIN_CORE_NAMESPACE, metadata.author(), xmlBehavior);
        writeElementIfPresent(writer, "dc", "subject", DocxConstants.DUBLIN_CORE_NAMESPACE, metadata.subject(), xmlBehavior);

        if (metadata.keywords() != null && !metadata.keywords().isEmpty()) {
            writer.writeElementString("cp", "keywords", DocxConstants.CORE_PROPERTIES_NAMESPACE,
                    XmlText.clean(String.join(", ", metadata.keywords()), xmlBehavior));
        }

        writeElementIfPresent(writer, "dc", "language", DocxConstants.DUBLIN_CORE_NAMESPACE, metadata.language(), xmlBehavior);

        if (metadata.created() != null) {
            String value = metadata.created().withOffsetSameInstant(java.time.ZoneOffset.UTC).format(W3CDTF);
            writeTimestamp(writer, "created", value);
            writeTimestamp(writer, "modified", value);
        }

        writer.writeEndElement();
    }

    private static void writeTimestamp(XmlWriter writer, String localName, String value) {
        writer.writeStartElement("dcterms", localName, DocxConstants.DUBLIN_CORE_TERMS_NAMESPACE);
        writer.writeAttributeString("xsi", "type", DocxConstants.XML_SCHEMA_INSTANCE_NAMESPACE, "dcterms:W3CDTF");
        writer.writeString(value);
        writer.writeEndElement();
    }

    private static void writeAppProperties(XmlWriter writer) {
        writer.writeStartElement("Properties", DocxConstants.EXTENDED_PROPERTIES_NAMESPACE);
        writer.writeElementString("Application", DocxConstants.EXTENDED_PROPERTIES_NAMESPACE, "Reglet");
        writer.writeEndElement();
    }

    /** Writes each custom XML part with its properties part ({@code itemProps}) and the relationships. */
    private static void writeCustomXmlParts(OpcPackageWriter opc, List<CustomXmlPart> parts, int[] next) {
        for (int index = 0; index < parts.size(); index++) {
            int number = index + 1;
            String item = "customXml/item" + number + ".xml";
            String props = "customXml/itemProps" + number + ".xml";
            String xml = parts.get(index).xml();
            // A stable id from the content keeps the output deterministic.
            String itemId = parts.get(index).itemId() != null
                    ? NetGuid.parseBraced(parts.get(index).itemId())
                    : NetGuid.fromBytesBraced(md5(xml.getBytes(StandardCharsets.UTF_8)));

            opc.addBinaryPart(item, xml.getBytes(StandardCharsets.UTF_8));
            opc.addOverride(props, DocxConstants.CUSTOM_XML_PROPERTIES_CONTENT_TYPE);
            opc.writeXmlPart(props, writer -> {
                writer.writeStartElement("ds", "datastoreItem", DocxConstants.CUSTOM_XML_PROPERTIES_NAMESPACE);
                writer.writeAttributeString("ds", "itemID", DocxConstants.CUSTOM_XML_PROPERTIES_NAMESPACE, itemId.toUpperCase(Locale.ROOT));
                writer.writeEndElement();
            });
            opc.addRelationship(item, new OpcRelationship("rId1", DocxConstants.CUSTOM_XML_PROPERTIES_RELATIONSHIP, "itemProps" + number + ".xml"));
            opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship("rId" + next[0]++, DocxConstants.CUSTOM_XML_RELATIONSHIP, "../" + item));
        }
    }

    private static byte[] md5(byte[] data) {
        try {
            return java.security.MessageDigest.getInstance("MD5").digest(data);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void writeCustomProperties(XmlWriter writer, Map<String, String> properties, InvalidXmlCharacterBehavior xmlBehavior) {
        writer.writeStartElement("Properties", DocxConstants.CUSTOM_PROPERTIES_NAMESPACE);
        writer.writeAttributeString("xmlns", "vt", null, DocxConstants.VARIANT_TYPES_NAMESPACE);

        int pid = 2;
        for (Map.Entry<String, String> entry : new TreeMap<>(properties).entrySet()) {
            writer.writeStartElement("property");
            writer.writeAttributeString("fmtid", "{D5CDD505-2E9C-101B-9397-08002B2CF9AE}");
            writer.writeAttributeString("pid", Integer.toString(pid));
            writer.writeAttributeString("name", entry.getKey());
            writer.writeElementString("vt", "lpwstr", DocxConstants.VARIANT_TYPES_NAMESPACE, XmlText.clean(entry.getValue(), xmlBehavior));
            writer.writeEndElement();
            pid++;
        }

        writer.writeEndElement();
    }

    private static void writeElementIfPresent(XmlWriter writer, String prefix, String localName, String namespaceUri, String value,
            InvalidXmlCharacterBehavior xmlBehavior) {
        if (value != null && !value.isEmpty()) {
            writer.writeElementString(prefix, localName, namespaceUri, XmlText.clean(value, xmlBehavior));
        }
    }

    static long twips(Length length) {
        return DocxUnits.scaled(length.points(), 20);
    }

    static long halfPoints(Length length) {
        return DocxUnits.scaled(length.points(), 2);
    }

    private static void writeWAttribute(XmlWriter writer, String localName, long value) {
        writer.writeAttributeString("w", localName, W, Long.toString(value));
    }

    private static void writeWAttribute(XmlWriter writer, String localName, String value) {
        writer.writeAttributeString("w", localName, W, value);
    }
}
