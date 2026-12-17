package com.maganati.reglet.docx;

import com.maganati.reglet.internal.ZipTimestamp;
import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableStyle;
import com.maganati.reglet.TemplateContent;
import com.maganati.reglet.internal.BookmarkScan;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.DocumentLimits;
import com.maganati.reglet.internal.ImageGuard;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetUri;
import com.maganati.reglet.internal.NumberingLookup;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.TableScan;
import com.maganati.reglet.internal.TemplatePackage;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.XmlFragment;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XmlException;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipOutputStream;

/**
 * Writes a {@link PortableDocument} based on a DOCX template: the package of the template is adopted, the
 * {@code {{Name}}} placeholders in {@code word/document.xml} are bound in the body and headers/footers, and for
 * inserted images/lists media, relationships and numbering are added.
 */
final class DocxTemplateWriter {
    private static final XNamespace W = XNamespace.get(DocxConstants.WORDPROCESSING_ML);
    private static final XNamespace WP = XNamespace.get(DocxConstants.DRAWING_WORDPROCESSING_NAMESPACE);
    private static final XNamespace CT = XNamespace.get("http://schemas.openxmlformats.org/package/2006/content-types");
    private static final XNamespace PR = XNamespace.get("http://schemas.openxmlformats.org/package/2006/relationships");

    private static final String CONTENT_TYPES_PART = "[Content_Types].xml";
    private static final String DOCUMENT_RELS_PART = "word/_rels/document.xml.rels";

    private DocxTemplateWriter() {}

    private static XName w(String name) {
        return W.name(name);
    }

    @SuppressWarnings("try") // the scope only restores the style names on close
    static void build(PortableDocument document, DocumentTemplate template, OutputStream output, DocxWriteOptions options, UnsupportedFeatureHandler handler)
            throws IOException {
        try (DocxStyleNames.Scope styleNames = DocxStyleNames.use(document)) {
            buildCore(document, template, output, options, handler);
        } catch (ZipException exception) {
            throw new DocumentValidationException("The DOCX template is not a valid OPC package.", exception);
        } catch (XmlException exception) {
            throw new DocumentValidationException("The DOCX template contains invalid XML.", exception);
        }
    }

    private static XDocument load(ZipReader.Entry entry) throws IOException {
        return ReaderGuard.loadXml(TemplatePackage.readEntry(entry));
    }

    private record Media(String partName, byte[] data) {}

    private static void buildCore(PortableDocument document, DocumentTemplate template, OutputStream output, DocxWriteOptions options,
            UnsupportedFeatureHandler handler) throws IOException {
        DocumentLimits.enforce(document, options.limits());
        Cancellation.check();
        template.validateTypes();

        ZipReader source = new ZipReader(template.rawData());

        ZipReader.Entry documentEntry = source.entry(DocxConstants.DOCUMENT_PART);
        if (documentEntry == null) {
            throw new DocumentValidationException("The DOCX template contains no word/document.xml.");
        }
        XDocument documentXml = load(documentEntry);

        List<Block> bodyBlocks = new ArrayList<>();
        for (Section section : document.sections()) {
            bodyBlocks.addAll(section.blocks());
        }
        Map<String, TemplateContent> bindings = new LinkedHashMap<>(template.placeholders());
        List<List<XElement>> bodySections = null;
        boolean perSection = false;
        String bodyName = template.bodyPlaceholder();
        if (bodyName != null) {
            if (document.sections().size() > 1) {
                bodySections = splitBodySections(body(documentXml));
                perSection = bodySections.size() == document.sections().size();
                for (List<XElement> section : bodySections) {
                    perSection &= containsPlaceholder(section, bodyName);
                }
            }

            if (perSection) {
                // The body placeholder occurs once per template section; each occurrence receives the blocks of the
                // model section at the same position (S02/S03).
                bindings.remove(bodyName);
            } else {
                bindings.put(bodyName, TemplateContent.fromBlocks(bodyBlocks));
                if (document.sections().size() > 1) {
                    handler.report("DOCX: multiple sections in the template are merged into one area.");
                }
            }
        }

        // Which blocks are actually produced? (images, lists)
        List<Block> insertedBlocks = new ArrayList<>();
        for (TemplateContent content : bindings.values()) {
            insertedBlocks.addAll(content.blocks());
        }
        if (bodyName == null || perSection) {
            insertedBlocks.addAll(bodyBlocks);
        }

        XDocument contentTypes = loadOrCreate(source, CONTENT_TYPES_PART, CT.name("Types"));
        XDocument documentRels = loadOrCreate(source, DOCUMENT_RELS_PART, PR.name("Relationships"));
        XNamespace relationshipsNs = XNamespace.get(DocxConstants.RELATIONSHIPS);
        Set<String> bandIds = new HashSet<>();
        for (XElement node : documentXml.root().descendantsAndSelf()) {
            if (node.name().equals(w("headerReference")) || node.name().equals(w("footerReference"))) {
                String id = node.attributeValue(relationshipsNs.name("id"));
                if (id != null) {
                    bandIds.add(id);
                }
            }
        }
        Map<String, XDocument> bands = new LinkedHashMap<>();
        for (XElement relationship : documentRels.root().elements(PR.name("Relationship"))) {
            String type = relationship.attributeValue(XName.of("Type"));
            if (!bandIds.contains(relationship.attributeValue(XName.of("Id")))
                    || !(DocxConstants.HEADER_RELATIONSHIP.equals(type) || DocxConstants.FOOTER_RELATIONSHIP.equals(type))) {
                continue;
            }
            String relationshipTarget = relationship.attributeValue(XName.of("Target"));
            String part = relationshipTarget == null || "External".equals(relationship.attributeValue(XName.of("TargetMode")))
                    ? null : DocxPackageBuilder.resolveSourceTarget(DocxConstants.DOCUMENT_PART, relationshipTarget);
            if (part == null) {
                throw new DocumentValidationException("DOCX: invalid header or footer relationship.");
            }
            if (!bands.containsKey(part)) {
                ZipReader.Entry entry = source.entry(part);
                if (entry == null) {
                    throw new DocumentValidationException("DOCX: header or footer part '" + part + "' is missing.");
                }
                bands.put(part, load(entry));
            }
        }
        int[] nextRelationshipId = { maxRelationshipId(documentRels) + 1 };
        Set<String> usedMediaNames = new HashSet<>();
        for (ZipReader.Entry entry : source.entries()) {
            usedMediaNames.add(entry.fullName());
        }
        Map<ImageBlock, String> imageRelationships = new IdentityHashMap<>();
        List<Media> media = registerImages(documentRels, contentTypes, insertedBlocks, options, nextRelationshipId, usedMediaNames, imageRelationships);
        List<String> hyperlinkTargets = new ArrayList<>(DocxPackageBuilder.enumerateHyperlinks(insertedBlocks));
        for (TemplateContent content : bindings.values()) {
            hyperlinkTargets.addAll(DocxPackageBuilder.enumerateInlineHyperlinks(content.inlines()));
        }
        Map<String, String> hyperlinkRelationships = registerHyperlinks(documentRels, hyperlinkTargets, nextRelationshipId);

        ZipReader.Entry numberingEntry = source.entry(DocxConstants.NUMBERING_PART);
        XDocument numbering = numberingEntry == null ? null : load(numberingEntry);
        int[] numberingIds = numberingIds(numbering);
        int firstNumId = numberingIds[0];
        int maxAbstractNumId = numberingIds[1];
        boolean hasLists = insertedBlocks.stream().anyMatch(DocxTemplateWriter::anyList);

        ZipReader.Entry footnotesEntry = source.entry(DocxConstants.FOOTNOTES_PART);
        XDocument footnotes = footnotesEntry == null ? null : load(footnotesEntry);
        ZipReader.Entry endnotesEntry = source.entry(DocxConstants.ENDNOTES_PART);
        XDocument endnotes = endnotesEntry == null ? null : load(endnotesEntry);
        ZipReader.Entry commentsEntry = source.entry("word/comments.xml");
        XDocument comments = commentsEntry == null ? null : load(commentsEntry);
        Set<Integer> safeFootnotes = safeNoteIds(footnotes, "footnote");
        Set<Integer> safeEndnotes = safeNoteIds(endnotes, "endnote");
        Set<Integer> safeComments = safeCommentIds(comments);

        List<XDocument> bandsAndDocument = new ArrayList<>(bands.values());
        bandsAndDocument.add(documentXml);
        DocxWriteContext context = new DocxWriteContext(
                imageRelationships,
                options.invalidXmlCharacters(),
                handler,
                firstNumId,
                DocxPackageBuilder.nextId(max(bandsAndDocument, DocxTemplateWriter::maxDrawingId), "drawing ID"),
                DocxPackageBuilder.nextId(max(bandsAndDocument, DocxTemplateWriter::maxBookmarkId), "bookmark ID"),
                hyperlinkRelationships,
                new NumberingLookup(document.numbering()),
                DocxPackageBuilder.nextId(max(bandsAndDocument, DocxTemplateWriter::maxSdtId), "content control ID"),
                DocxPackageBuilder.nextId(max(bandsAndDocument, DocxTemplateWriter::maxRevisionId), "tracked change ID"),
                DocxPackageBuilder.nextId(maxNoteId(footnotes, "footnote"), "footnote ID"),
                DocxPackageBuilder.nextId(maxNoteId(endnotes, "endnote"), "endnote ID"),
                DocxPackageBuilder.nextId(maxCommentId(comments), "comment ID"));
        context.bookmarkRanges = BookmarkScan.collect(document).rangeNames();
        context.styles = document.styles();
        context.sourceStyles = document.sourceStyles() != null ? document.sourceStyles() : List.of();
        context.characterStyles = document.characterStyles();

        DocxTemplateBinder binder = new DocxTemplateBinder(context, contentWidthTwips(documentXml), handler, template.conditions(), template.repeats(),
                template.regionData(), options.limits(), safeFootnotes, safeEndnotes, safeComments,
                document.metadata().language() != null ? document.metadata().language() : templateLanguage(source));
        Set<String> found = new HashSet<>();
        if (perSection && bodySections != null) {
            // Bind each section in a temporary container: the binder treats a container's descendants as its content.
            // The elements move back into the body afterwards.
            List<XElement> wrappers = new ArrayList<>(bodySections.size());
            for (int index = 0; index < bodySections.size(); index++) {
                XElement wrapper = new XElement(w("body"));
                wrapper.add(bodySections.get(index));
                Map<String, TemplateContent> sectionBindings = new LinkedHashMap<>(bindings);
                sectionBindings.put(bodyName, TemplateContent.fromBlocks(document.sections().get(index).blocks()));
                found.addAll(binder.bind(wrapper, sectionBindings));
                wrappers.add(wrapper);
            }

            XElement body = body(documentXml);
            for (XElement element : new ArrayList<>(body.elements())) {
                element.remove();
            }
            for (XElement wrapper : wrappers) {
                body.add(new ArrayList<>(wrapper.nodes()));
            }
        } else {
            found.addAll(binder.bind(documentXml, bindings));
        }

        if (bodyName != null && !found.contains(bodyName)) {
            handler.report("DOCX: body placeholder '{{" + bodyName + "}}' was not found in the template; the content is appended.");
            binder.append(documentXml, bodyBlocks);
        } else if (bodyName == null && !bodyBlocks.isEmpty()) {
            binder.append(documentXml, bodyBlocks);
        }

        Map<String, TemplateContent> bandBindings = new LinkedHashMap<>(template.placeholders());
        Map<String, XDocument> bandRelationships = new LinkedHashMap<>();
        for (Map.Entry<String, XDocument> bandEntry : new ArrayList<>(bands.entrySet())) {
            Cancellation.check();
            String part = bandEntry.getKey();
            XElement root = bandEntry.getValue().root();
            if (root == null) {
                throw new DocumentValidationException("DOCX: header or footer has no root element.");
            }
            String bandText = concat(root.descendants(w("t")));
            boolean hasMergeField = false;
            for (XElement field : root.descendants(w("fldSimple"))) {
                String instr = field.attributeValue(w("instr"));
                hasMergeField |= instr != null && instr.toUpperCase(Locale.ROOT).contains("MERGEFIELD");
            }
            hasMergeField |= concat(root.descendants(w("instrText"))).toUpperCase(Locale.ROOT).contains("MERGEFIELD");
            if (!bandText.contains("{{") && !hasMergeField) {
                bands.remove(part);
                continue;
            }
            int slash = part.lastIndexOf('/');
            String relsPart = (slash < 0 ? "" : part.substring(0, slash + 1)) + "_rels/" + part.substring(slash + 1) + ".rels";
            XDocument rels = loadOrCreate(source, relsPart, PR.name("Relationships"));
            int[] nextId = { maxRelationshipId(rels) + 1 };
            List<TemplateContent> bandContents = new ArrayList<>();
            for (Map.Entry<String, TemplateContent> binding : bandBindings.entrySet()) {
                if (bandText.contains(DocumentTemplate.marker(binding.getKey()))) {
                    bandContents.add(binding.getValue());
                }
            }
            List<Block> bandBlocks = new ArrayList<>();
            for (TemplateContent content : bandContents) {
                bandBlocks.addAll(content.blocks());
            }
            Map<ImageBlock, String> bandImages = new IdentityHashMap<>();
            media.addAll(registerImages(rels, contentTypes, bandBlocks, options, nextId, usedMediaNames, bandImages));
            List<String> bandTargets = new ArrayList<>();
            for (TemplateContent content : bandContents) {
                bandTargets.addAll(DocxPackageBuilder.enumerateHyperlinks(content.blocks()));
                bandTargets.addAll(DocxPackageBuilder.enumerateInlineHyperlinks(content.inlines()));
            }
            Map<String, String> bandHyperlinks = registerHyperlinks(rels, bandTargets, nextId);
            for (XElement relationship : rels.root().elements(PR.name("Relationship"))) {
                if (bandImages.containsValue(relationship.attributeValue(XName.of("Id")))) {
                    String relationshipTarget = relationship.attributeValue(XName.of("Target"));
                    relationship.setAttributeValue(XName.of("Target"), relativeTarget(part, "word/" + relationshipTarget));
                }
            }
            context.imageRelationships = bandImages;
            context.hyperlinkRelationships = bandHyperlinks;
            context.bandName = root.name().equals(w("hdr")) ? "header" : "footer";
            found.addAll(binder.bind(root, bandBindings));
            if (rels.root().hasElements()) {
                bandRelationships.put(relsPart, rels);
            }
        }

        reportMissingBindings(template, found, handler);

        List<XDocument> noteParts = new ArrayList<>();
        noteParts.add(documentXml);
        if (footnotes != null) {
            noteParts.add(footnotes);
        }
        if (endnotes != null) {
            noteParts.add(endnotes);
        }
        noteParts.addAll(bands.values());
        Set<String> noteBookmarkNames = new HashSet<>();
        for (XDocument part : noteParts) {
            for (XElement bookmark : part.root().descendantsAndSelf(w("bookmarkStart"))) {
                String name = bookmark.attributeValue(w("name"));
                if (name != null) {
                    noteBookmarkNames.add(name);
                }
            }
        }

        int nextNoteBookmarkId = max(noteParts, DocxTemplateWriter::maxBookmarkId) + 1;
        long topLevelFootnotes = binder.noteClones.stream().filter(clone -> !clone.endnote()).count();
        long topLevelEndnotes = binder.noteClones.stream().filter(DocxTemplateBinder.NoteClone::endnote).count();
        List<DocxTemplateBinder.CommentClone> bodyCommentClones = binder.commentClones;
        NoteCloneContext noteContext = new NoteCloneContext(footnotes, endnotes, comments, noteBookmarkNames, handler);
        noteContext.nextFootnoteId = maxNoteId(footnotes, "footnote") + 1 + (int) topLevelFootnotes;
        noteContext.nextEndnoteId = maxNoteId(endnotes, "endnote") + 1 + (int) topLevelEndnotes;
        noteContext.nextCommentId = maxCommentId(comments) + 1 + bodyCommentClones.size();
        noteContext.nextBookmarkId = nextNoteBookmarkId;
        for (DocxTemplateBinder.CommentClone clone : bodyCommentClones) {
            applyCommentClone(noteContext, clone.sourceId(), clone.newId());
        }

        boolean footnotesChanged = applyNoteClones(noteContext, false, binder.noteClones.stream().filter(clone -> !clone.endnote()).toList());
        boolean endnotesChanged = applyNoteClones(noteContext, true, binder.noteClones.stream().filter(DocxTemplateBinder.NoteClone::endnote).toList());
        boolean commentsChanged = noteContext.commentsChanged;

        XDocument stylesPart = addMissingStyles(source, document, insertedBlocks, options.invalidXmlCharacters());
        XDocument numberingPart = updateNumbering(numbering, contentTypes, documentRels, hasLists, context.usedNumbering(), firstNumId, maxAbstractNumId, nextRelationshipId);

        // write package: adopt the template entries and replace the changed parts.
        boolean signedTemplate = source.entries().stream().anyMatch(item -> DocxPackageBuilder.startsWithIgnoreCase(item.fullName(), DocxSignatureWriter.FOLDER));
        ZipOutputStream target = new ZipOutputStream(new FilterOutputStream(output) {
            @Override
            public void write(byte[] buffer, int offset, int count) throws IOException {
                out.write(buffer, offset, count);
            }

            @Override
            public void close() throws IOException {
                flush();
            }
        });
        boolean documentRelsWritten = false;

        for (ZipReader.Entry entry : source.entries()) {
            String name = entry.fullName();
            if (name.endsWith("/") || name.substring(name.lastIndexOf('/') + 1).isEmpty()
                    || DocxPackageBuilder.startsWithIgnoreCase(name, DocxSignatureWriter.FOLDER)) {
                continue;
            }

            XDocument bandXml = bands.get(name);
            if (bandXml != null) {
                writeEntry(target, name, TemplatePackage.saveXml(bandXml));
                continue;
            }
            XDocument bandRels = bandRelationships.remove(name);
            if (bandRels != null) {
                writeEntry(target, name, TemplatePackage.saveXml(bandRels));
                continue;
            }
            byte[] data;
            if (name.equals(DocxConstants.DOCUMENT_PART)) {
                data = TemplatePackage.saveXml(documentXml);
            } else if (name.equals(DocxConstants.STYLES_PART) && stylesPart != null) {
                data = TemplatePackage.saveXml(stylesPart);
            } else if (name.equals(DocxConstants.NUMBERING_PART) && numberingPart != null) {
                data = TemplatePackage.saveXml(numberingPart);
            } else if (name.equals(CONTENT_TYPES_PART)) {
                if (contentTypes.root() != null) {
                    for (XElement element : new ArrayList<>(contentTypes.root().elements(CT.name("Override")))) {
                        String partName = element.attributeValue(XName.of("PartName"));
                        if (partName != null && DocxPackageBuilder.startsWithIgnoreCase(partName, "/" + DocxSignatureWriter.FOLDER)) {
                            element.remove();
                        }
                    }
                }
                data = TemplatePackage.saveXml(contentTypes);
            } else if (name.equals("_rels/.rels") && signedTemplate) {
                XDocument packageRelationships = load(entry);
                if (packageRelationships.root() != null) {
                    for (XElement element : new ArrayList<>(packageRelationships.root().elements())) {
                        if (DocxSignatureWriter.ORIGIN_RELATIONSHIP.equals(element.attributeValue(XName.of("Type")))) {
                            element.remove();
                        }
                    }
                }
                data = TemplatePackage.saveXml(packageRelationships);
                handler.report("DOCX: the signature of the template is removed; it does not cover the filled document.");
            } else if (name.equals(DOCUMENT_RELS_PART)) {
                data = TemplatePackage.saveXml(documentRels);
                documentRelsWritten = true;
            } else if (name.equals(DocxConstants.FOOTNOTES_PART) && footnotesChanged && footnotes != null) {
                data = TemplatePackage.saveXml(footnotes);
            } else if (name.equals(DocxConstants.ENDNOTES_PART) && endnotesChanged && endnotes != null) {
                data = TemplatePackage.saveXml(endnotes);
            } else if (name.equals("word/comments.xml") && commentsChanged && comments != null) {
                data = TemplatePackage.saveXml(comments);
            } else {
                data = TemplatePackage.readEntry(entry);
            }
            writeEntry(target, name, data);
        }

        // new parts: numbering (if the template had none) and media.
        if (numberingPart != null && source.entry(DocxConstants.NUMBERING_PART) == null) {
            writeEntry(target, DocxConstants.NUMBERING_PART, TemplatePackage.saveXml(numberingPart));
        }

        if (!documentRelsWritten && documentRels.root().hasElements()) {
            writeEntry(target, DOCUMENT_RELS_PART, TemplatePackage.saveXml(documentRels));
        }

        for (Media item : media) {
            writeEntry(target, item.partName(), item.data());
        }
        for (Map.Entry<String, XDocument> rels : bandRelationships.entrySet()) {
            writeEntry(target, rels.getKey(), TemplatePackage.saveXml(rels.getValue()));
        }
        target.close();
    }

    /** {@code baseUri.MakeRelativeUri(target)} for two part names, unescaped: the path from the folder of the source. */
    static String relativeTarget(String sourcePart, String targetPart) {
        String[] from = sourcePart.split("/", -1);
        String[] to = targetPart.split("/", -1);
        int common = 0;
        while (common < from.length - 1 && common < to.length - 1 && from[common].equals(to[common])) {
            common++;
        }
        StringBuilder result = new StringBuilder();
        for (int i = common; i < from.length - 1; i++) {
            result.append("../");
        }
        for (int i = common; i < to.length; i++) {
            result.append(to[i]);
            if (i < to.length - 1) {
                result.append('/');
            }
        }
        return NetUri.unescapeDataString(result.toString());
    }

    private static String concat(List<XElement> elements) {
        StringBuilder text = new StringBuilder();
        for (XElement element : elements) {
            text.append(element.value());
        }
        return text.toString();
    }

    private static int max(List<XDocument> documents, java.util.function.ToIntFunction<XDocument> value) {
        int max = 0;
        boolean any = false;
        for (XDocument document : documents) {
            int current = value.applyAsInt(document);
            max = any ? Math.max(max, current) : current;
            any = true;
        }
        return max;
    }

    /** Registers inserted images as media parts and relationships. */
    private static List<Media> registerImages(XDocument documentRels, XDocument contentTypes, List<Block> blocks, DocxWriteOptions options,
            int[] nextRelationshipId, Set<String> usedMediaNames, Map<ImageBlock, String> relationships) {
        List<Media> result = new ArrayList<>();
        Set<ImageBlock> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ImageBlock image : DocxPackageBuilder.withRasterFallbacks(DocxPackageBuilder.enumerateImages(blocks))) {
            if (!seen.add(image)) {
                continue;
            }
            ImageGuard.check(image, options.limits());

            String extension = image.mediaType() == ImageMediaType.SVG ? "svg" : image.mediaType() == ImageMediaType.PNG ? "png" : "jpeg";
            String contentType = image.mediaType() == ImageMediaType.SVG ? DocxConstants.SVG_CONTENT_TYPE
                    : image.mediaType() == ImageMediaType.PNG ? DocxConstants.PNG_CONTENT_TYPE : DocxConstants.JPEG_CONTENT_TYPE;
            String partName = nextMediaName(usedMediaNames, extension);

            ensureContentTypeDefault(contentTypes, extension, contentType);

            String relationshipId = "rId" + nextRelationshipId[0]++;
            documentRels.root().add(new XElement(PR.name("Relationship"),
                    new XAttribute(XName.of("Id"), relationshipId),
                    new XAttribute(XName.of("Type"), DocxConstants.IMAGE_RELATIONSHIP),
                    new XAttribute(XName.of("Target"), partName.substring("word/".length()))));

            relationships.put(image, relationshipId);
            result.add(new Media(partName, image.rawData()));
        }
        return result;
    }

    private static String nextMediaName(Set<String> used, String extension) {
        for (int index = 1;; index++) {
            String name = "word/media/image" + index + "." + extension;
            if (used.add(name)) {
                return name;
            }
        }
    }

    /** Registers the external hyperlinks of inserted content as relationships of the part. A {@code #bookmark} needs none. */
    private static Map<String, String> registerHyperlinks(XDocument relationships, List<String> targets, int[] nextRelationshipId) {
        Map<String, String> result = new HashMap<>();
        for (String target : targets) {
            if (target.startsWith("#") || result.containsKey(target)) {
                continue;
            }

            String relationshipId = "rId" + nextRelationshipId[0]++;
            relationships.root().add(new XElement(PR.name("Relationship"),
                    new XAttribute(XName.of("Id"), relationshipId),
                    new XAttribute(XName.of("Type"), DocxConstants.HYPERLINK_RELATIONSHIP),
                    new XAttribute(XName.of("Target"), target),
                    new XAttribute(XName.of("TargetMode"), "External")));
            result.put(target, relationshipId);
        }
        return result;
    }

    /** Adds the numbering definitions if needed; the numbering document, or null if no lists occur and none exists. */
    private static XDocument updateNumbering(XDocument numbering, XDocument contentTypes, XDocument documentRels, boolean hasLists,
            List<DocxWriteContext.UsedNumbering> definitions, int firstNumId, int maxAbstractNumId, int[] nextRelationshipId) {
        if (!hasLists) {
            return numbering;
        }

        if (numbering == null) {
            numbering = new XDocument(new XElement(w("numbering")));
            ensureContentTypeOverride(contentTypes, "/word/numbering.xml", DocxConstants.NUMBERING_CONTENT_TYPE);
            documentRels.root().add(new XElement(PR.name("Relationship"),
                    new XAttribute(XName.of("Id"), "rId" + nextRelationshipId[0]++),
                    new XAttribute(XName.of("Type"), DocxConstants.NUMBERING_RELATIONSHIP),
                    new XAttribute(XName.of("Target"), "numbering.xml")));
        }

        appendNumberingDefinitions(numbering, maxAbstractNumId + 1, definitions);
        return numbering;
    }

    /** Adds one definition per used numbering definition; the {@code w:abstractNum} elements stand before all {@code w:num}. */
    private static void appendNumberingDefinitions(XDocument numbering, int firstAbstractNumId, List<DocxWriteContext.UsedNumbering> definitions) {
        XElement root = numbering.root();
        if (root == null) {
            throw new DocumentValidationException("DOCX: numbering.xml without a root element.");
        }

        List<XElement> abstractElements = new ArrayList<>();
        List<XElement> numElements = new ArrayList<>();
        for (int index = 0; index < definitions.size(); index++) {
            int abstractId = firstAbstractNumId + index;
            DocxWriteContext.UsedNumbering definition = definitions.get(index);
            abstractElements.add(fragmentElement(writer -> DocxPackageBuilder.writeAbstractNum(writer, abstractId, definition.definition())));
            numElements.add(fragmentElement(writer -> DocxPackageBuilder.writeNum(writer, definition.numId(), abstractId)));
        }

        List<XElement> nums = root.elements(w("num"));
        if (!nums.isEmpty()) {
            for (XElement element : abstractElements) {
                nums.get(0).addBeforeSelf(element);
            }
        } else {
            root.add(abstractElements);
        }
        root.add(numElements);
    }

    private static int[] numberingIds(XDocument numbering) {
        if (numbering == null) {
            return new int[] { 1, -1 };
        }

        int maxNumId = 0;
        for (XElement num : numbering.root().descendantsAndSelf(w("num"))) {
            Integer value = parseInt(num.attributeValue(w("numId")));
            if (value != null) {
                maxNumId = Math.max(maxNumId, value);
            }
        }

        Integer maxAbstractId = null;
        for (XElement entry : numbering.root().descendantsAndSelf(w("abstractNum"))) {
            Integer value = parseInt(entry.attributeValue(w("abstractNumId")));
            if (value != null) {
                maxAbstractId = maxAbstractId == null ? value : Math.max(maxAbstractId, value);
            }
        }
        return new int[] { maxNumId + 1, maxAbstractId != null ? maxAbstractId : -1 };
    }

    private static long contentWidthTwips(XDocument document) {
        List<XElement> sections = document.root().descendantsAndSelf(w("sectPr"));
        XElement section = sections.isEmpty() ? null : sections.get(sections.size() - 1);
        XElement pageSize = section != null ? section.element(w("pgSz")) : null;
        XElement margins = section != null ? section.element(w("pgMar")) : null;

        Integer width = parseInt(pageSize != null ? pageSize.attributeValue(w("w")) : null);
        Integer left = parseInt(margins != null ? margins.attributeValue(w("left")) : null);
        Integer right = parseInt(margins != null ? margins.attributeValue(w("right")) : null);
        return Math.max(1, (long) (width != null ? width : 11906) - (left != null ? left : 1440) - (right != null ? right : 1440));
    }

    /**
     * The template's styles with the character and table styles of the model that it lacks, so a reference of inserted
     * content resolves; null when nothing is missing. A style the template defines stays the template's.
     */
    private static XDocument addMissingStyles(ZipReader source, PortableDocument document, List<Block> insertedBlocks, InvalidXmlCharacterBehavior xmlBehavior)
            throws IOException {
        ZipReader.Entry entry = source.entry(DocxConstants.STYLES_PART);
        XDocument styles = entry != null ? load(entry) : null;
        if (styles == null || styles.root() == null) {
            return null;
        }
        XElement root = styles.root();

        Set<String> existing = new HashSet<>();
        for (XElement style : root.elements(w("style"))) {
            String id = style.attributeValue(w("styleId"));
            if (id != null) {
                existing.add(id);
            }
        }
        Set<String> missing = new HashSet<>();
        for (var style : document.characterStyles()) {
            if (!existing.contains(style.name())) {
                missing.add(style.name());
            }
        }
        for (TableBlock table : TableScan.enumerate(insertedBlocks)) {
            TableStyle style = table.style();
            if (style != null && !existing.contains(style.name())) {
                missing.add(style.name());
            }
        }
        if (missing.isEmpty()) {
            return null;
        }

        PortableDocument styleDocument = document.withSections(List.of(new Section(insertedBlocks)));
        for (XElement style : DocxPackageBuilder.renderStyles(styleDocument, xmlBehavior).elements(w("style"))) {
            String type = style.attributeValue(w("type"));
            String id = style.attributeValue(w("styleId"));
            if (("character".equals(type) || "table".equals(type)) && missing.contains(id != null ? id : "")) {
                root.add(style);
            }
        }
        return styles;
    }

    /** The default language of the template's styles, if it states one. */
    private static String templateLanguage(ZipReader source) throws IOException {
        ZipReader.Entry entry = source.entry(DocxConstants.STYLES_PART);
        if (entry == null) {
            return null;
        }
        List<XElement> lang = load(entry).root().descendantsAndSelf(w("lang"));
        return lang.isEmpty() ? null : lang.get(0).attributeValue(w("val"));
    }

    private static int maxOf(List<XElement> elements, java.util.function.Function<XElement, String> value, int fallback) {
        Integer max = null;
        for (XElement element : elements) {
            Integer parsed = parseInt(value.apply(element));
            if (parsed != null) {
                max = max == null ? parsed : Math.max(max, parsed);
            }
        }
        return max != null ? max : fallback;
    }

    private static int maxDrawingId(XDocument document) {
        List<XElement> nodes = new ArrayList<>();
        for (XElement element : document.root().descendants()) {
            if (element.name().equals(WP.name("docPr")) || element.name().localName().equals("cNvPr")) {
                nodes.add(element);
            }
        }
        return maxOf(nodes, element -> element.attributeValue(XName.of("id")), 0);
    }

    private static int maxBookmarkId(XDocument document) {
        List<XElement> nodes = new ArrayList<>(document.root().descendants(w("bookmarkStart")));
        nodes.addAll(document.root().descendants(w("bookmarkEnd")));
        return maxOf(nodes, element -> element.attributeValue(w("id")), 0);
    }

    private static int maxSdtId(XDocument document) {
        return maxOf(document.root().descendants(w("sdtPr")), properties -> {
            XElement id = properties.element(w("id"));
            return id != null ? id.attributeValue(w("val")) : null;
        }, 0);
    }

    private static boolean isRevision(XElement element) {
        if (!element.name().namespace().equals(W)) {
            return false;
        }
        String local = element.name().localName();
        return local.equals("ins") || local.equals("del") || local.equals("moveFrom") || local.equals("moveTo") || local.endsWith("Change");
    }

    private static int maxRevisionId(XDocument document) {
        List<XElement> nodes = new ArrayList<>();
        for (XElement element : document.root().descendants()) {
            if (isRevision(element)) {
                nodes.add(element);
            }
        }
        return maxOf(nodes, element -> element.attributeValue(w("id")), 0);
    }

    private static int maxNoteId(XDocument notes, String localName) {
        return notes == null ? 0 : maxOf(notes.root().descendants(w(localName)), note -> note.attributeValue(w("id")), 0);
    }

    private static int maxCommentId(XDocument comments) {
        return comments == null ? 0 : maxOf(comments.root().descendants(w("comment")), comment -> comment.attributeValue(w("id")), 0);
    }

    private static Set<Integer> safeCommentIds(XDocument comments) {
        Set<Integer> result = new HashSet<>();
        if (comments != null) {
            for (XElement comment : comments.root().descendants(w("comment"))) {
                Integer id = parseInt(comment.attributeValue(w("id")));
                if (id != null) {
                    result.add(id);
                }
            }
        }
        return result;
    }

    private static Set<Integer> safeNoteIds(XDocument notes, String localName) {
        Set<Integer> result = new HashSet<>();
        if (notes == null) {
            return result;
        }

        for (XElement note : notes.root().descendants(w(localName))) {
            Integer id = parseInt(note.attributeValue(w("id")));
            if (id != null && isSafeNote(note)) {
                result.add(id);
            }
        }
        return result;
    }

    private static final class NoteCloneContext {
        final XDocument footnotes;
        final XDocument endnotes;
        final XDocument comments;
        final Set<String> bookmarkNames;
        final UnsupportedFeatureHandler handler;
        int nextFootnoteId;
        int nextEndnoteId;
        int nextCommentId;
        int nextBookmarkId;
        boolean commentsChanged;
        final Set<String> path = new HashSet<>();

        NoteCloneContext(XDocument footnotes, XDocument endnotes, XDocument comments, Set<String> bookmarkNames, UnsupportedFeatureHandler handler) {
            this.footnotes = footnotes;
            this.endnotes = endnotes;
            this.comments = comments;
            this.bookmarkNames = bookmarkNames;
            this.handler = handler;
        }
    }

    private static boolean applyNoteClones(NoteCloneContext context, boolean endnote, List<DocxTemplateBinder.NoteClone> clones) {
        XDocument notes = endnote ? context.endnotes : context.footnotes;
        String localName = endnote ? "endnote" : "footnote";
        if (notes == null || notes.root() == null) {
            return false;
        }

        boolean changed = false;
        for (DocxTemplateBinder.NoteClone clone : clones) {
            XElement source = findNote(notes, localName, clone.sourceId());
            if (source == null) {
                context.handler.report("DOCX: the " + localName + " '" + clone.sourceId() + "' to clone is missing from the template.");
                continue;
            }

            if (!isSafeNote(source)) {
                context.handler.report("DOCX: the " + localName + " '" + clone.sourceId() + "' contains content that cannot be duplicated; it remains shared.");
                continue;
            }

            duplicateNote(context, source, localName, clone.sourceId(), clone.newId(), 0);
            changed = true;
        }
        return changed;
    }

    /** Copies a note, renames its bookmarks and duplicates nested notes recursively. */
    private static void duplicateNote(NoteCloneContext context, XElement source, String localName, int sourceId, int newId, int depth) {
        if (depth > 8) {
            context.handler.report("DOCX: the nested notes below '" + localName + "' " + sourceId + " are too deep to duplicate.");
            return;
        }

        XDocument notes = localName.equals("endnote") ? context.endnotes : context.footnotes;
        if (notes == null || notes.root() == null) {
            return;
        }

        String key = localName + "\u0000" + sourceId;
        if (!context.path.add(key)) {
            context.handler.report("DOCX: the " + localName + " '" + sourceId + "' references itself; it is not duplicated.");
            return;
        }

        try {
            XElement clone = new XElement(source);
            clone.setAttributeValue(w("id"), Integer.toString(newId));
            int[] nextBookmarkId = { context.nextBookmarkId };
            renameNoteBookmarks(clone, context.bookmarkNames, nextBookmarkId);
            context.nextBookmarkId = nextBookmarkId[0];

            Map<Integer, Integer> commentIds = new HashMap<>();
            for (XElement node : new ArrayList<>(clone.descendants())) {
                if (!node.name().equals(w("commentReference")) && !node.name().equals(w("commentRangeStart")) && !node.name().equals(w("commentRangeEnd"))) {
                    continue;
                }
                Integer sourceCommentId = parseInt(node.attributeValue(w("id")));
                if (sourceCommentId == null) {
                    continue;
                }

                Integer newCommentId = commentIds.get(sourceCommentId);
                if (newCommentId == null) {
                    if (findComment(context.comments, sourceCommentId) == null) {
                        context.handler.report("DOCX: the comment '" + sourceCommentId + "' in a copied note is missing from the template.");
                        continue;
                    }

                    newCommentId = context.nextCommentId++;
                    applyCommentClone(context, sourceCommentId, newCommentId);
                    commentIds.put(sourceCommentId, newCommentId);
                }
                node.setAttributeValue(w("id"), Integer.toString(newCommentId));
            }

            for (XElement reference : new ArrayList<>(clone.descendants())) {
                if (!reference.name().equals(w("footnoteReference")) && !reference.name().equals(w("endnoteReference"))) {
                    continue;
                }
                boolean nestedEndnote = reference.name().equals(w("endnoteReference"));
                String nestedLocal = nestedEndnote ? "endnote" : "footnote";
                XDocument nestedNotes = nestedEndnote ? context.endnotes : context.footnotes;
                Integer nestedSourceId = parseInt(reference.attributeValue(w("id")));
                if (nestedNotes == null || nestedSourceId == null) {
                    continue;
                }

                XElement nestedSource = findNote(nestedNotes, nestedLocal, nestedSourceId);
                if (nestedSource == null) {
                    context.handler.report("DOCX: the nested " + nestedLocal + " '" + nestedSourceId + "' is missing from the template.");
                    continue;
                }

                if (!isSafeNote(nestedSource)) {
                    context.handler.report("DOCX: the nested " + nestedLocal + " '" + nestedSourceId + "' contains content that cannot be duplicated; it remains shared.");
                    continue;
                }

                int nestedNewId = nestedEndnote ? context.nextEndnoteId++ : context.nextFootnoteId++;
                reference.setAttributeValue(w("id"), Integer.toString(nestedNewId));
                duplicateNote(context, nestedSource, nestedLocal, nestedSourceId, nestedNewId, depth + 1);
            }

            notes.root().add(clone);
        } finally {
            context.path.remove(key);
        }
    }

    private static XElement findNote(XDocument notes, String localName, int id) {
        if (notes == null) {
            return null;
        }
        for (XElement note : notes.root().descendants(w(localName))) {
            Integer parsed = parseInt(note.attributeValue(w("id")));
            if (parsed != null && parsed == id) {
                return note;
            }
        }
        return null;
    }

    private static XElement findComment(XDocument comments, int id) {
        return findNote(comments, "comment", id);
    }

    private static boolean applyCommentClone(NoteCloneContext context, int sourceId, int newId) {
        XElement source = context.comments != null && context.comments.root() != null ? findComment(context.comments, sourceId) : null;
        if (source == null) {
            context.handler.report("DOCX: the comment '" + sourceId + "' to clone is missing from the template.");
            return false;
        }

        XElement clone = new XElement(source);
        clone.setAttributeValue(w("id"), Integer.toString(newId));
        removeCommentParagraphIds(clone);
        int[] nextBookmarkId = { context.nextBookmarkId };
        renameNoteBookmarks(clone, context.bookmarkNames, nextBookmarkId);
        context.nextBookmarkId = nextBookmarkId[0];
        context.comments.root().add(clone);
        context.commentsChanged = true;
        return true;
    }

    /** Removes paragraph ids that commentsExtended/commentsIds would associate with the source. */
    private static void removeCommentParagraphIds(XElement comment) {
        XNamespace word2010 = XNamespace.get("http://schemas.microsoft.com/office/word/2010/wordml");
        XNamespace word2012 = XNamespace.get("http://schemas.microsoft.com/office/word/2012/wordml");
        for (XElement paragraph : comment.descendants(w("p"))) {
            for (XName name : List.of(word2010.name("paraId"), word2010.name("textId"), word2012.name("paraId"))) {
                if (paragraph.attribute(name) != null) {
                    paragraph.attribute(name).remove();
                }
            }
        }
    }

    private static boolean isSafeNote(XElement note) {
        for (XElement node : note.descendants()) {
            XName name = node.name();
            if (name.equals(w("sectPr")) || name.equals(w("sdt")) || name.equals(w("ins")) || name.equals(w("del"))
                    || name.equals(w("moveFrom")) || name.equals(w("moveTo"))) {
                return false;
            }
        }
        return true;
    }

    /** Gives the bookmarks of a copied note a fresh id and a unique name. */
    private static void renameNoteBookmarks(XElement clone, Set<String> bookmarkNames, int[] nextBookmarkId) {
        for (XElement start : new ArrayList<>(clone.descendants(w("bookmarkStart")))) {
            String oldId = start.attributeValue(w("id"));
            String oldName = start.attributeValue(w("name"));
            if (oldId == null || oldName == null || oldName.isEmpty()) {
                continue;
            }

            String newName = oldName;
            int suffix = 2;
            while (!bookmarkNames.add(newName)) {
                newName = oldName + "_" + suffix++;
            }

            String newId = Integer.toString(nextBookmarkId[0]++);
            start.setAttributeValue(w("id"), newId);
            start.setAttributeValue(w("name"), newName);
            for (XElement end : clone.descendants(w("bookmarkEnd"))) {
                if (oldId.equals(end.attributeValue(w("id")))) {
                    end.setAttributeValue(w("id"), newId);
                }
            }

            for (XElement link : clone.descendants(w("hyperlink"))) {
                if (oldName.equals(link.attributeValue(w("anchor")))) {
                    link.setAttributeValue(w("anchor"), newName);
                }
            }
        }
    }

    private static int maxRelationshipId(XDocument documentRels) {
        if (documentRels.root() == null) {
            return 0;
        }
        int max = 0;
        for (XElement relationship : documentRels.root().elements(PR.name("Relationship"))) {
            String id = relationship.attributeValue(XName.of("Id"));
            if (id != null && id.startsWith("rId")) {
                Integer value = parseInt(id.substring(3));
                max = Math.max(max, value != null ? value : 0);
            }
        }
        return max;
    }

    private static void ensureContentTypeDefault(XDocument contentTypes, String extension, String contentType) {
        XElement root = contentTypes.root();
        if (root == null) {
            throw new DocumentValidationException("DOCX: template without a [Content_Types].xml root.");
        }
        for (XElement entry : root.elements(CT.name("Default"))) {
            if (extension.equalsIgnoreCase(entry.attributeValue(XName.of("Extension")))) {
                return;
            }
        }
        root.add(new XElement(CT.name("Default"), new XAttribute(XName.of("Extension"), extension), new XAttribute(XName.of("ContentType"), contentType)));
    }

    private static void ensureContentTypeOverride(XDocument contentTypes, String partName, String contentType) {
        XElement root = contentTypes.root();
        if (root == null) {
            throw new DocumentValidationException("DOCX: template without a [Content_Types].xml root.");
        }
        for (XElement entry : root.elements(CT.name("Override"))) {
            if (partName.equals(entry.attributeValue(XName.of("PartName")))) {
                return;
            }
        }
        root.add(new XElement(CT.name("Override"), new XAttribute(XName.of("PartName"), partName), new XAttribute(XName.of("ContentType"), contentType)));
    }

    private static boolean anyList(Block block) {
        if (block instanceof ListBlock) {
            return true;
        }
        if (block instanceof TableBlock table) {
            for (TableRow row : table.rows()) {
                for (TableCell cell : row.cells()) {
                    if (cell.blocks().stream().anyMatch(DocxTemplateWriter::anyList)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static XDocument loadOrCreate(ZipReader source, String partName, XName rootName) throws IOException {
        ZipReader.Entry entry = source.entry(partName);
        return entry == null ? new XDocument(new XElement(rootName)) : load(entry);
    }

    private static XElement fragmentElement(Consumer<XmlWriter> write) {
        XElement single = null;
        for (XNode node : XmlFragment.write(write, DocxTemplateBinder.FRAGMENT_NAMESPACES)) {
            if (node instanceof XElement element) {
                if (single != null) {
                    throw new IllegalStateException("Sequence contains more than one element");
                }
                single = element;
            }
        }
        if (single == null) {
            throw new IllegalStateException("Sequence contains no elements");
        }
        return single;
    }

    private static XElement body(XDocument document) {
        XElement body = document.root() != null ? document.root().element(w("body")) : null;
        if (body == null) {
            throw new DocumentValidationException("The DOCX template contains no w:body.");
        }
        return body;
    }

    /**
     * Splits the body at its section breaks. A {@code w:sectPr} paragraph closes the section it belongs to; the final
     * {@code w:sectPr} remains with the last section.
     */
    private static List<List<XElement>> splitBodySections(XElement body) {
        List<List<XElement>> sections = new ArrayList<>();
        List<XElement> current = new ArrayList<>();
        for (XElement child : body.elements()) {
            if (child.name().equals(w("sectPr")) && child.parent() == body) {
                if (!current.isEmpty()) {
                    current.add(child);
                } else if (!sections.isEmpty()) {
                    sections.get(sections.size() - 1).add(child);
                }
                continue;
            }

            current.add(child);
            XElement pPr = child.element(w("pPr"));
            if (child.name().equals(w("p")) && pPr != null && pPr.element(w("sectPr")) != null) {
                sections.add(current);
                current = new ArrayList<>();
            }
        }

        if (!current.isEmpty()) {
            sections.add(current);
        }
        return sections;
    }

    /** Whether a section contains the marker of a placeholder in its text. */
    private static boolean containsPlaceholder(List<XElement> section, String name) {
        StringBuilder text = new StringBuilder();
        for (XElement element : section) {
            text.append(concat(element.descendants(w("t"))));
        }
        return text.toString().contains(DocumentTemplate.marker(name));
    }

    /** Reports bindings whose placeholder never occurred in the body or a band. */
    private static void reportMissingBindings(DocumentTemplate template, Set<String> found, UnsupportedFeatureHandler handler) {
        for (String name : new TreeMap<>(template.placeholders()).keySet()) {
            if (!found.contains(name) && !name.equals(template.bodyPlaceholder())) {
                handler.report("DOCX: the bound placeholder '{{" + name + "}}' is not present in the template; its content is not written.");
            }
        }
    }

    private static void writeEntry(ZipOutputStream archive, String name, byte[] data) {
        try {
            ZipEntry entry = new ZipEntry(name);
            entry.setTimeLocal(ZipTimestamp.FIXED);
            archive.putNextEntry(entry);
            archive.write(data);
            archive.closeEntry();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static Integer parseInt(String value) {
        return NetFormat.tryParseInt(value);
    }
}
