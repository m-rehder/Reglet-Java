package com.maganati.reglet.pdf;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageRefField;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PictureWatermark;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.WriteProgress;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.internal.BookmarkScan;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ClosingParagraph;
import com.maganati.reglet.internal.CountingOutputStream;
import com.maganati.reglet.internal.DocumentLimits;
import com.maganati.reglet.internal.FigureIndexScan;
import com.maganati.reglet.internal.HeadingScan;
import com.maganati.reglet.internal.MarkScan;
import com.maganati.reglet.internal.NumberingLookup;
import com.maganati.reglet.internal.ReferenceScan;
import com.maganati.reglet.internal.TableScan;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.pdf.internal.PdfStandardSecurity;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** Builds the PDF of a document: layout passes for page numbers, then the final file with all its parts. */
final class PdfDocumentBuilder {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> STANDARD_INFO_KEYS = Set.of("Title", "Author", "Subject", "Keywords", "Creator", "Producer", "CreationDate", "ModDate", "Trapped");

    private record LayoutPass(List<Integer> tocPages, List<Integer> collectedTocPages, Integer totalPages, Map<String, Integer> bookmarkPages,
            Map<String, Integer> collectedBookmarkPages) {
        static final LayoutPass NONE = new LayoutPass(null, null, null, null, null);
    }

    private PdfDocumentBuilder() {}

    static int build(PortableDocument document, OutputStream output, PdfWriteOptions options, UnsupportedFeatureHandler handler) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(handler, "handler");
        Cancellation.check();
        DocumentLimits.enforce(document, options.limits());
        if (options.pdfA() == PdfAConformance.PDF_A2B && options.attachments() != null && !options.attachments().isEmpty()) {
            throw new IllegalArgumentException("Attachments are not allowed in PDF/A-2; use PDF/A-3 instead.");
        }
        if (options.pdfA() != PdfAConformance.NONE && options.encryption() != null) {
            throw new IllegalArgumentException("PDF/A requires an unencrypted document; encryption and PDF/A cannot be combined.");
        }
        if (options.pdfA() != PdfAConformance.NONE && options.iccProfile() != null && !PdfAWriter.isRgbOutputProfile(options.iccProfile())) {
            throw new DocumentValidationException("PDF/A needs an ICC printer or monitor profile in RGB as PdfWriteOptions.IccProfile.", "options");
        }
        if (options.signature() != null && options.encryption() != null) {
            throw new IllegalArgumentException("A signed document cannot be encrypted; the signature covers the plain bytes.");
        }
        // The key is checked before the layout, not after the whole document was written.
        if (options.signature() != null && !"RSA".equalsIgnoreCase(options.signature().privateKey().getAlgorithm())) {
            throw new IllegalArgumentException("The signature certificate has no RSA private key.");
        }
        // OF-C03: an internal link whose bookmark is absent or sits in a header/footer has no working destination.
        for (ReferenceScan.UnresolvedReference reference : ReferenceScan.find(document, true)) {
            if (reference.kind() == ReferenceScan.ReferenceKind.LINK || reference.kind() == ReferenceScan.ReferenceKind.FIELD_REFERENCE) {
                handler.report("PDF: " + reference.message());
            }
        }
        // The table of contents, NUMPAGES and PAGEREF need numbers only a layout pass knows (phase AA, Z04).
        List<HeaderFooter> bands = bands(document, options);
        boolean needsToc = hasTableOfContents(document);
        boolean needsPageCount = bands.stream().anyMatch(band -> containsInline(band.blocks(), PageCountField.class))
                || document.sections().stream().anyMatch(section -> containsInline(section.blocks(), PageCountField.class));
        boolean needsPageRefs = bands.stream().anyMatch(band -> containsInline(band.blocks(), PageRefField.class))
                || document.sections().stream().anyMatch(section -> containsInline(section.blocks(), PageRefField.class)) || FigureIndexScan.hasListBlock(document);
        if (needsToc || needsPageCount || needsPageRefs) {
            List<Integer> pages = null;
            Integer totalPages = null;
            Map<String, Integer> bookmarkPages = null;
            int lastCount = 0;
            for (int pass = 0; pass < 3; pass++) {
                List<Integer> collected = new ArrayList<>();
                Map<String, Integer> collectedBookmarks = new HashMap<>();

                // The first pass only counts, its output is never read. A later pass works with the numbers the final pass
                // would get, so once they turn out stable its output is the document: it is kept in memory, and the document
                // is laid out twice instead of three times (a signature needs the final pass of its own).
                ByteArrayOutputStream kept = pass > 0 && options.signature() == null ? new ByteArrayOutputStream() : null;
                UnsupportedFeatureHandler passHandler = handler.fork();
                int count = buildCore(document, new CountingOutputStream(kept != null ? kept : OutputStream.nullOutputStream()), options, passHandler,
                        new LayoutPass(needsToc ? pages : null, needsToc ? collected : null, needsPageCount ? (totalPages != null ? totalPages : 0) : null,
                                needsPageRefs ? bookmarkPages : null, needsPageRefs ? collectedBookmarks : null),
                        false, lastCount);
                boolean stable = (!needsToc || (pages != null && pages.equals(collected))) && (!needsPageCount || Objects.equals(totalPages, count))
                        && (!needsPageRefs || (bookmarkPages != null && bookmarkPages.equals(collectedBookmarks)));
                if (stable && kept != null) {
                    handler.adopt(passHandler);
                    try {
                        kept.writeTo(output);
                    } catch (IOException exception) {
                        throw new UncheckedIOException(exception);
                    }
                    return count;
                }

                lastCount = count;
                pages = needsToc ? collected : null;
                totalPages = needsPageCount ? count : null;
                bookmarkPages = needsPageRefs ? collectedBookmarks : null;
                if (stable) {
                    break;
                }
            }
            return buildCore(document, output, options, handler, new LayoutPass(pages, null, totalPages, bookmarkPages, null), true, lastCount);
        }
        return buildCore(document, output, options, handler, LayoutPass.NONE, true, 0);
    }

    private static List<HeaderFooter> bands(PortableDocument document, PdfWriteOptions options) {
        List<HeaderFooter> result = new ArrayList<>();
        if (options.pageTemplate() != null) {
            addIfPresent(result, options.pageTemplate().header());
            addIfPresent(result, options.pageTemplate().footer());
        }
        for (Section section : document.sections()) {
            addIfPresent(result, section.header());
            addIfPresent(result, section.footer());
            addIfPresent(result, section.firstHeader());
            addIfPresent(result, section.firstFooter());
            addIfPresent(result, section.evenHeader());
            addIfPresent(result, section.evenFooter());
        }
        return result;
    }

    private static void addIfPresent(List<HeaderFooter> list, HeaderFooter band) {
        if (band != null) {
            list.add(band);
        }
    }

    private static boolean containsInline(List<Block> blocks, Class<? extends Inline> type) {
        for (Block block : blocks) {
            boolean found = switch (block) {
                case Paragraph paragraph -> containsInlineIn(paragraph.inlines(), type);
                case Heading heading -> containsInlineIn(heading.inlines(), type);
                case ListBlock list -> list.items().stream().anyMatch(item -> containsInline(item.blocks(), type));
                case TableBlock table -> table.rows().stream().anyMatch(row -> row.cells().stream().anyMatch(cell -> containsInline(cell.blocks(), type)));
                default -> false;
            };
            if (found) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsInlineIn(List<Inline> inlines, Class<? extends Inline> type) {
        return inlines.stream().anyMatch(inline -> type.isInstance(inline) || (inline instanceof Hyperlink hyperlink && containsInlineIn(hyperlink.inlines(), type)));
    }

    private static boolean hasTableOfContents(PortableDocument document) {
        return document.sections().stream().anyMatch(section -> containsTableOfContents(section.blocks()));
    }

    private static boolean containsTableOfContents(List<Block> blocks) {
        for (Block block : blocks) {
            if (block instanceof TableOfContents) {
                return true;
            }
            if (block instanceof ListBlock list && list.items().stream().anyMatch(item -> containsTableOfContents(item.blocks()))) {
                return true;
            }
            if (block instanceof TableBlock table && table.rows().stream().anyMatch(row -> row.cells().stream().anyMatch(cell -> containsTableOfContents(cell.blocks())))) {
                return true;
            }
        }
        return false;
    }

    private static int buildCore(PortableDocument document, OutputStream output, PdfWriteOptions options, UnsupportedFeatureHandler handler, LayoutPass pass,
            boolean finalPass, int expectedPages) {
        PdfFileWriter file = new PdfFileWriter(output);
        // BJ02: the signature field and the signature dictionary (with the placeholders).
        PdfSignatureWriter signature = null;
        if (finalPass && options.signature() != null) {
            if (!(output instanceof SeekableBuffer buffer)) {
                throw new IllegalStateException("A signed PDF is built in memory.");
            }
            signature = new PdfSignatureWriter(file, buffer, options.signature());
        }
        int catalogObject = file.reserveObject();
        int pagesObject = file.reserveObject();
        int infoObject = file.reserveObject();
        int resourcesObject = file.reserveObject();
        int metadataObject = file.reserveObject();
        // Phase AD (AD02): encryption; the document ID takes part in the key derivation.
        PdfStandardSecurity security = null;
        int encryptObject = -1;
        byte[] idOriginal = null;
        byte[] idChanging = null;
        if (options.encryption() != null) {
            idOriginal = new byte[16];
            RANDOM.nextBytes(idOriginal);
            idChanging = new byte[16];
            RANDOM.nextBytes(idChanging);
            encryptObject = file.reserveObject();
            security = PdfStandardSecurity.create(options.encryption().userPassword(), options.encryption().ownerPassword(), options.encryption().permissions());
            file.enableEncryption(security, encryptObject);
        }
        PdfResourceManager resources = new PdfResourceManager();
        PdfImageManager images = new PdfImageManager(file, resources, options.limits(), handler, options.pdfA() != PdfAConformance.NONE);
        // watermark transparency (S04) as a graphics state (ca/CA).
        String watermarkExtGState = null;
        if (options.pageTemplate() != null && options.pageTemplate().watermark() != null) {
            watermarkExtGState = addWatermarkExtGState(file, resources, "Watermark", options.pageTemplate().watermark().opacity());
        }
        // OF-B09: a picture watermark is embedded like a normal image and drawn behind the content.
        String pictureWatermarkExtGState = null;
        PdfPictureWatermark pictureWatermark = null;
        if (options.pageTemplate() != null && options.pageTemplate().pictureWatermark() != null) {
            PictureWatermark picture = options.pageTemplate().pictureWatermark();
            pictureWatermarkExtGState = addWatermarkExtGState(file, resources, "PictureWatermark", picture.opacity());
            pictureWatermark = registerPictureWatermark(picture, images, handler);
        }
        PdfStandardFontManager standardFonts = new PdfStandardFontManager(file, resources);
        FontCollection allFonts = mergeFonts(options);
        PdfTrueTypeFontManager embeddedFonts = new PdfTrueTypeFontManager(file, resources, options.kerning(), options.ligatures());
        PdfFontCatalog fontCatalog = new PdfFontCatalog(standardFonts, embeddedFonts, allFonts != null ? allFonts.where(FontFace::canEmbed) : null,
                options.pdfA() != PdfAConformance.NONE, document.defaults().fontFamily(),
                allFonts != null ? allFonts.where(face -> !face.canEmbed()) : null, handler, options.pdfUA());
        // Headers, footers and page decoration are drawn on every page; their warnings are reported once each.
        List<WriteWarning> pageWarnings = new ArrayList<>();
        UnsupportedFeatureHandler pageHandler = new UnsupportedFeatureHandler(handler.behavior(), pageWarnings);
        PdfStructureTree structure = new PdfStructureTree(file);
        PdfOutline outline = new PdfOutline(file);
        PdfPageRenderer renderer = new PdfPageRenderer(file, resources, fontCatalog, structure, pagesObject, resourcesObject,
                new PdfPageDecoration(options.pageTemplate(), watermarkExtGState, pictureWatermarkExtGState, pictureWatermark, pageHandler));
        renderer.totalPages = pass.totalPages();
        renderer.maxPages = options.limits().maxPages();
        renderer.signatureWidget = signature != null ? signature.fieldObject() : null;
        renderer.pdfAnnotations = options.annotations() != null ? options.annotations() : List.of();
        renderer.writeAnnotationAppearances = options.pdfA() != PdfAConformance.NONE;
        renderer.writeComments = options.comments() == PdfCommentMode.ANNOTATIONS;
        renderer.forms = new PdfFormWriter(file, fontCatalog, resourcesObject, handler, options.pdfA() != PdfAConformance.NONE);
        // OF-B07: a raster image embedded in an SVG image and a transparency group of one.
        renderer.registerImage = (bytes, mediaType) -> {
            PdfImageHandle handle = images.image(new ImageBlock(bytes, mediaType));
            return new PdfPageRenderer.RegisteredImage(handle.resourceName(), handle.width(), handle.height());
        };
        renderer.registerForm = renderer::registerSvgForm;
        renderer.registerMask = renderer::registerSvgMask;
        renderer.registerAlphaMask = renderer::registerSvgAlphaMask;
        PdfFieldContext fields = new PdfFieldContext(document.metadata(), pass.bookmarkPages(), pass.collectedBookmarkPages(), ReferenceScan.bandOnlyBookmarks(document),
                BookmarkScan.collect(document).texts());
        fields.lists = FigureIndexScan.hasListBlock(document) ? PdfListMarks.collect(document) : null;
        NumberingLookup numbering = new NumberingLookup(document.numbering());
        List<PdfBlockRenderer.HeadingEntry> headings = HeadingScan.collect(document, 6).stream()
                .map(entry -> new PdfBlockRenderer.HeadingEntry(entry.level(), entry.text())).toList();
        boolean applyDefaults = document.sourcePackage() == null;
        PdfBlockRenderer blocks = new PdfBlockRenderer(renderer, images, handler, outline, headings, numbering, pass.tocPages(), pass.collectedTocPages(), fields,
                options.hyphenation(), false, applyDefaults);
        // Headers and footers are drawn by a renderer of their own, so that their state does not mix with the body.
        PdfBlockRenderer bandBlocks = new PdfBlockRenderer(renderer, images, pageHandler, outline, List.of(), numbering, null, null, fields, options.hyphenation(),
                true, applyDefaults);
        List<com.maganati.reglet.ParagraphStyle> sourceStyles = document.sourceStyles() != null ? document.sourceStyles() : List.of();
        if (options.progress() != null) {
            // The total is the page count of the previous layout pass, 0 while it is unknown.
            renderer.pageListener = page -> options.progress().accept(new WriteProgress("page", page, expectedPages));
        }
        renderer.bandRenderer = bandContent -> bandBlocks.renderBand(bandContent, document.defaults(), document.styles(), sourceStyles);
        for (int sectionIndex = 0; sectionIndex < document.sections().size(); sectionIndex++) {
            Cancellation.check();
            Section section = document.sections().get(sectionIndex);
            renderer.beginSection(section);
            // Like Word: a page break that ends a section is absorbed when the next section starts a new page anyway.
            List<Block> sectionBlocks = section.blocks();
            if (sectionIndex + 1 < document.sections().size() && !sectionBlocks.isEmpty() && sectionBlocks.get(sectionBlocks.size() - 1) instanceof PageBreak
                    && renderer.startsNewPage(document.sections().get(sectionIndex + 1))) {
                sectionBlocks = sectionBlocks.subList(0, sectionBlocks.size() - 1);
            }
            blocks.render(sectionBlocks, document.defaults(), document.characterStyles(), document.styles(), sourceStyles);
            // The paragraph the DOCX writer puts at a section end and after a table that ends the body, set as Word does.
            if (sectionIndex + 1 < document.sections().size() || (!section.blocks().isEmpty() && !ClosingParagraph.endsWithParagraph(section.blocks(), false))) {
                blocks.renderClosingParagraph();
            }
            if (options.progress() != null) {
                options.progress().accept(new WriteProgress("section", sectionIndex + 1, document.sections().size()));
            }
        }
        blocks.renderEndnotes();
        blocks.writeOutlineEntries();
        List<Integer> pageObjects = renderer.finish();
        PdfFormWriter forms = renderer.forms;
        forms.complete();
        for (String message : new LinkedHashSet<>(pageWarnings.stream().map(WriteWarning::message).toList())) {
            handler.report(message);
        }
        // PDF/UA wants every font embedded; the standard fonts cannot be (phase 11d): such a file does not claim it.
        boolean claimsUA = options.pdfUA() && !standardFonts.used;
        if (options.pdfUA()) {
            if (standardFonts.used) {
                handler.report("PDF/UA: text is drawn with a standard font (Helvetica, Times or Courier), which is not embedded, so the file does not claim PDF/UA; provide the fonts in PdfWriteOptions.FontCollection or PdfWriteOptions.Fonts.");
            }
            if (document.metadata().title() == null || document.metadata().title().isEmpty()) {
                handler.report("PDF/UA: the document has no title; set DocumentMetadata.Title.");
            }
            if (document.metadata().language() == null || document.metadata().language().isEmpty()) {
                handler.report("PDF/UA: the document has no language; set DocumentMetadata.Language.");
            }
            if (structure.hasFigureWithoutAlt()) {
                handler.report("PDF/UA: an image has no alternative text.");
            }
        }

        structure.write();
        outline.write();
        Integer destinationNamesObject = outline.hasNamedDestinations() ? outline.writeNames() : null;
        Integer outputIntentObject = null;
        List<Integer> attachmentFiles = List.of();
        Integer attachmentNamesObject = null;
        if (options.pdfA() != PdfAConformance.NONE) {
            outputIntentObject = PdfAWriter.writeOutputIntent(file, options);
        }
        if (options.attachments() != null && !options.attachments().isEmpty()) {
            PdfAWriter.Attachments written = PdfAWriter.writeAttachments(file, options.attachments());
            attachmentFiles = written.files();
            attachmentNamesObject = written.namesTree();
        }
        file.writeObject(pagesObject, tokens -> tokens.writeDictionary(pagesDictionary -> {
            pagesDictionary.writeName("Type");
            pagesDictionary.writeName("Pages");
            pagesDictionary.writeName("Kids");
            pagesDictionary.writeArray(kids -> pageObjects.forEach(kids::writeReference));
            pagesDictionary.writeName("Count");
            pagesDictionary.writeInteger(pageObjects.size());
        }));
        PdfStandardSecurity securityHandler = security;
        PdfSignatureWriter signer = signature;
        Integer outputIntent = outputIntentObject;
        List<Integer> files = attachmentFiles;
        Integer attachmentNames = attachmentNamesObject;
        file.writeObject(catalogObject, tokens -> tokens.writeDictionary(catalog -> {
            catalog.writeName("Type");
            catalog.writeName("Catalog");
            catalog.writeName("Pages");
            catalog.writeReference(pagesObject);
            if (securityHandler != null) {
                // AES-256 (AESV3) in a PDF 1.7 file: Adobe extension level 8.
                catalog.writeName("Extensions");
                catalog.writeDictionary(extensions -> {
                    extensions.writeName("ADBE");
                    extensions.writeDictionary(adbe -> {
                        adbe.writeName("BaseVersion");
                        adbe.writeName("1.7");
                        adbe.writeName("ExtensionLevel");
                        adbe.writeInteger(8);
                    });
                });
            }
            catalog.writeName("StructTreeRoot");
            catalog.writeReference(structure.rootObject());
            catalog.writeName("MarkInfo");
            catalog.writeDictionary(markInfo -> {
                markInfo.writeName("Marked");
                markInfo.writeBoolean(true);
            });
            catalog.writeName("ViewerPreferences");
            catalog.writeDictionary(preferences -> {
                preferences.writeName("DisplayDocTitle");
                preferences.writeBoolean(true);
                // OF-F02: the window flags of the viewer.
                writeViewerFlag(preferences, "HideToolbar", options.viewerPreferences(), PdfViewerPreferences.HIDE_TOOLBAR);
                writeViewerFlag(preferences, "HideMenubar", options.viewerPreferences(), PdfViewerPreferences.HIDE_MENU_BAR);
                writeViewerFlag(preferences, "HideWindowUI", options.viewerPreferences(), PdfViewerPreferences.HIDE_WINDOW_UI);
                writeViewerFlag(preferences, "FitWindow", options.viewerPreferences(), PdfViewerPreferences.FIT_WINDOW);
                writeViewerFlag(preferences, "CenterWindow", options.viewerPreferences(), PdfViewerPreferences.CENTER_WINDOW);
                writeViewerFlag(preferences, "FullScreen", options.viewerPreferences(), PdfViewerPreferences.FULL_SCREEN);
            });
            // OF-F02: the page layout and the mode the viewer opens the document in.
            writePageLayout(catalog, options.pageLayout());
            writePageMode(catalog, options.pageMode());
            catalog.writeName("Metadata");
            catalog.writeReference(metadataObject);
            if (signer != null || forms.hasFields()) {
                // BJ02: the signature field of the document; ADR-0024: the form fields.
                catalog.writeName("AcroForm");
                catalog.writeDictionary(acroForm -> {
                    acroForm.writeName("Fields");
                    acroForm.writeArray(fieldObjects -> {
                        if (signer != null) {
                            fieldObjects.writeReference(signer.fieldObject());
                        }
                        forms.fields().forEach(fieldObjects::writeReference);
                    });
                    if (forms.hasFields()) {
                        // PDF/A needs an embedded font here, so the font of the document is used.
                        acroForm.writeName("DA");
                        acroForm.writeLiteralString("/" + forms.defaultFontResource() + " 0 Tf 0 g");
                        acroForm.writeName("DR");
                        if (options.pdfA() != PdfAConformance.NONE) {
                            acroForm.writeReference(resourcesObject);
                        } else {
                            acroForm.writeDictionary(dr -> {
                                dr.writeName("Font");
                                dr.writeDictionary(fontResources -> {
                                    fontResources.writeName("Helv");
                                    fontResources.writeDictionary(helvetica -> {
                                        helvetica.writeName("Type");
                                        helvetica.writeName("Font");
                                        helvetica.writeName("Subtype");
                                        helvetica.writeName("Type1");
                                        helvetica.writeName("BaseFont");
                                        helvetica.writeName("Helvetica");
                                        helvetica.writeName("Encoding");
                                        helvetica.writeName("WinAnsiEncoding");
                                    });
                                });
                            });
                        }
                    }
                    if (signer != null) {
                        // SignaturesExist | AppendOnly (ISO 32000-1, 12.7.2).
                        acroForm.writeName("SigFlags");
                        acroForm.writeInteger(3);
                    }
                });
                if (signer != null && signer.dssObject() >= 0) {
                    // The PAdES baseline: the document security store with the certificate.
                    catalog.writeName("DSS");
                    catalog.writeReference(signer.dssObject());
                }
            }
            if (outputIntent != null) {
                catalog.writeName("OutputIntents");
                catalog.writeArray(intents -> intents.writeReference(outputIntent));
            }
            if (!files.isEmpty()) {
                catalog.writeName("AF");
                catalog.writeArray(array -> files.forEach(array::writeReference));
            }
            if (outline.hasOutline()) {
                catalog.writeName("Outlines");
                catalog.writeReference(outline.rootObject());
            }
            if (attachmentNames != null || destinationNamesObject != null) {
                catalog.writeName("Names");
                catalog.writeDictionary(names -> {
                    if (destinationNamesObject != null) {
                        names.writeName("Dests");
                        names.writeReference(destinationNamesObject);
                    }
                    if (attachmentNames != null) {
                        names.writeName("EmbeddedFiles");
                        names.writeReference(attachmentNames);
                    }
                });
            }
            if (document.metadata().language() != null && !document.metadata().language().isEmpty()) {
                catalog.writeName("Lang");
                catalog.writeLiteralString(document.metadata().language());
            }
        }));
        file.writeObject(infoObject, tokens -> writeInfo(tokens, document.metadata()));
        file.writeStreamObject(metadataObject, buildXmp(document.metadata(), options.pdfA(), claimsUA), "/Type /Metadata /Subtype /XML");
        // The embedded fonts are written last: only now the drawn glyphs are known.
        embeddedFonts.finish();
        file.writeObject(resourcesObject, resources::write);
        if (security != null) {
            file.writeObject(encryptObject, tokens -> writeEncryptDictionary(tokens, securityHandler));
        }
        if (options.pdfA() != PdfAConformance.NONE) {
            byte[][] id = PdfAWriter.documentId(document.metadata());
            idOriginal = id[0];
            idChanging = id[1];
        }
        if (options.comments() == PdfCommentMode.ANNOTATIONS && MarkScan.comments(document).elsewhere() > 0) {
            handler.report("PDF: a comment in a header, footer or note is not written.");
        }
        TableScan.reportEmptyTables(document, handler, "PDF");
        // OF-F01: an annotation without a page would be written nowhere, so say so.
        if (options.annotations() != null) {
            for (PdfAnnotation annotation : options.annotations()) {
                if (annotation.page() > pageObjects.size()) {
                    handler.report("PDF: the annotation on page " + annotation.page() + " is skipped; the document has " + pageObjects.size() + " page(s).");
                }
            }
        }
        // BJ02: the signature objects belong to the cross-reference table, so they are written before it.
        if (signature != null) {
            signature.writeObjects(!pageObjects.isEmpty() ? pageObjects.get(0) : null);
        }
        file.complete(catalogObject, infoObject, idOriginal, idChanging, security == null ? null : encryptObject);
        // The signature covers the finished file (without the signature value itself).
        if (signature != null) {
            signature.sign();
        }
        return pageObjects.size();
    }

    private static void writeEncryptDictionary(PdfTokenWriter tokens, PdfStandardSecurity security) {
        tokens.writeDictionary(encrypt -> {
            encrypt.writeName("Filter");
            encrypt.writeName("Standard");
            encrypt.writeName("V");
            encrypt.writeInteger(5);
            encrypt.writeName("R");
            encrypt.writeInteger(6);
            encrypt.writeName("Length");
            encrypt.writeInteger(256);
            encrypt.writeName("CF");
            encrypt.writeDictionary(cf -> {
                cf.writeName("StdCF");
                cf.writeDictionary(standard -> {
                    standard.writeName("CFM");
                    standard.writeName("AESV3");
                    standard.writeName("Length");
                    standard.writeInteger(32);
                    standard.writeName("AuthEvent");
                    standard.writeName("DocOpen");
                });
            });
            encrypt.writeName("StmF");
            encrypt.writeName("StdCF");
            encrypt.writeName("StrF");
            encrypt.writeName("StdCF");
            encrypt.writeName("O");
            encrypt.writeHexString(security.o);
            encrypt.writeName("U");
            encrypt.writeHexString(security.u);
            encrypt.writeName("OE");
            encrypt.writeHexString(security.oe);
            encrypt.writeName("UE");
            encrypt.writeHexString(security.ue);
            encrypt.writeName("Perms");
            encrypt.writeHexString(security.perms);
            encrypt.writeName("P");
            encrypt.writeInteger(security.permissions);
        });
    }

    static void writeInfo(PdfTokenWriter tokens, DocumentMetadata metadata) {
        tokens.writeDictionary(info -> {
            // Same text as the XMP copy, which PDF/A requires to match.
            writeStringIfPresent(info, "Title", xmpText(metadata.title()));
            writeStringIfPresent(info, "Author", xmpText(metadata.author()));
            writeStringIfPresent(info, "Subject", metadata.subject());
            writeStringIfPresent(info, "Creator", xmpText(metadata.creator()));
            if (metadata.keywords() != null && !metadata.keywords().isEmpty()) {
                info.writeName("Keywords");
                info.writeLiteralString(String.join(", ", metadata.keywords()));
            }
            info.writeName("Producer");
            info.writeLiteralString("Reglet");
            if (metadata.created() != null) {
                info.writeName("CreationDate");
                info.writeLiteralString(formatPdfDate(metadata.created()));
            }
            if (metadata.customProperties() != null && !metadata.customProperties().isEmpty()) {
                for (Map.Entry<String, String> entry : new TreeMap<>(metadata.customProperties()).entrySet()) {
                    if (STANDARD_INFO_KEYS.contains(entry.getKey())) {
                        throw new DocumentValidationException("PDF: the custom property '" + entry.getKey() + "' uses a reserved Info key.");
                    }
                    info.writeName(entry.getKey());
                    info.writeLiteralString(entry.getValue());
                }
            }
        });
    }

    private static String formatPdfDate(OffsetDateTime value) {
        StringBuilder builder = new StringBuilder("D:");
        builder.append(value.format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")));
        int offset = value.getOffset().getTotalSeconds();
        if (offset == 0) {
            return builder.append('Z').toString();
        }
        builder.append(offset > 0 ? '+' : '-');
        int absolute = Math.abs(offset);
        builder.append(String.format("%02d", absolute / 3600)).append("'").append(String.format("%02d", (absolute / 60) % 60)).append("'");
        return builder.toString();
    }

    /** The PDF/A extension schema that describes the {@code pdfuaid} namespace (ISO 14289-1, 5). */
    private static final String PDF_UA_EXTENSION_SCHEMA =
            "<rdf:Description rdf:about=\"\" xmlns:pdfaExtension=\"http://www.aiim.org/pdfa/ns/extension/\" xmlns:pdfaSchema=\"http://www.aiim.org/pdfa/ns/schema#\" xmlns:pdfaProperty=\"http://www.aiim.org/pdfa/ns/property#\">\n"
            + "<pdfaExtension:schemas><rdf:Bag><rdf:li rdf:parseType=\"Resource\">\n"
            + "<pdfaSchema:schema>PDF/UA Universal Accessibility Schema</pdfaSchema:schema>\n"
            + "<pdfaSchema:namespaceURI>http://www.aiim.org/pdfua/ns/id/</pdfaSchema:namespaceURI>\n"
            + "<pdfaSchema:prefix>pdfuaid</pdfaSchema:prefix>\n"
            + "<pdfaSchema:property><rdf:Seq><rdf:li rdf:parseType=\"Resource\">\n"
            + "<pdfaProperty:name>part</pdfaProperty:name>\n"
            + "<pdfaProperty:valueType>Integer</pdfaProperty:valueType>\n"
            + "<pdfaProperty:category>internal</pdfaProperty:category>\n"
            + "<pdfaProperty:description>Indicates, which part of ISO 14289 standard is followed</pdfaProperty:description>\n"
            + "</rdf:li></rdf:Seq></pdfaSchema:property>\n"
            + "</rdf:li></rdf:Bag></pdfaExtension:schemas>\n"
            + "</rdf:Description>\n";

    static byte[] buildXmp(DocumentMetadata metadata, PdfAConformance pdfA, boolean pdfUA) {
        StringBuilder builder = new StringBuilder();
        builder.append("<?xpacket begin=\"﻿\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n");
        builder.append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">\n");
        builder.append("<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n");
        builder.append(
                "<rdf:Description rdf:about=\"\" xmlns:pdf=\"http://ns.adobe.com/pdf/1.3/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\"");
        if (pdfA != PdfAConformance.NONE) {
            builder.append(" xmlns:pdfaid=\"http://www.aiim.org/pdfa/ns/id/\"");
        }
        if (pdfUA) {
            builder.append(" xmlns:pdfuaid=\"http://www.aiim.org/pdfua/ns/id/\"");
        }
        builder.append(">\n");
        builder.append("<pdf:Producer>Reglet</pdf:Producer>\n");
        if (pdfA != PdfAConformance.NONE) {
            builder.append("<pdfaid:part>").append(pdfA == PdfAConformance.PDF_A3B ? "3" : "2").append("</pdfaid:part>\n");
            builder.append("<pdfaid:conformance>B</pdfaid:conformance>\n");
        }
        if (pdfUA) {
            builder.append("<pdfuaid:part>1</pdfuaid:part>\n");
        }
        if (metadata.title() != null && !metadata.title().isEmpty()) {
            builder.append("<dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">").append(escapeXml(metadata.title())).append("</rdf:li></rdf:Alt></dc:title>\n");
        }
        if (metadata.author() != null && !metadata.author().isEmpty()) {
            builder.append("<dc:creator><rdf:Seq><rdf:li>").append(escapeXml(metadata.author())).append("</rdf:li></rdf:Seq></dc:creator>\n");
        }
        if (metadata.creator() != null && !metadata.creator().isEmpty()) {
            builder.append("<xmp:CreatorTool>").append(escapeXml(metadata.creator())).append("</xmp:CreatorTool>\n");
        }
        if (metadata.language() != null && !metadata.language().isEmpty()) {
            builder.append("<dc:language><rdf:Bag><rdf:li>").append(escapeXml(metadata.language())).append("</rdf:li></rdf:Bag></dc:language>\n");
        }
        builder.append("</rdf:Description>\n");
        if (pdfUA && pdfA != PdfAConformance.NONE) {
            // PDF/A-2 and -3 accept only predefined XMP schemas or described ones; pdfuaid is not predefined.
            builder.append(PDF_UA_EXTENSION_SCHEMA);
        }
        builder.append("</rdf:RDF>\n</x:xmpmeta>\n");
        builder.append("<?xpacket end=\"w\"?>");
        return builder.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String xmpText(String value) {
        return value == null ? null : XmlText.clean(value, InvalidXmlCharacterBehavior.REPLACE);
    }

    private static String escapeXml(String value) {
        return xmpText(value).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static void writeStringIfPresent(PdfTokenWriter tokens, String name, String value) {
        if (value != null && !value.isEmpty()) {
            tokens.writeName(name);
            tokens.writeLiteralString(value);
        }
    }

    private static String addWatermarkExtGState(PdfFileWriter file, PdfResourceManager resources, String name, double opacity) {
        int extGStateObject = file.reserveObject();
        file.writeObject(extGStateObject, tokens -> tokens.writeDictionary(state -> {
            state.writeName("Type");
            state.writeName("ExtGState");
            state.writeName("ca");
            state.writeNumber(opacity);
            state.writeName("CA");
            state.writeNumber(opacity);
        }));
        return resources.addExtGState(name, extGStateObject);
    }

    private static PdfPictureWatermark registerPictureWatermark(PictureWatermark picture, PdfImageManager images, UnsupportedFeatureHandler handler) {
        if (picture.mediaType() == ImageMediaType.SVG) {
            handler.report("PDF: an SVG picture watermark is not supported; use PNG or JPEG.");
            return null;
        }
        PdfImageHandle handle = images.image(new ImageBlock(picture.rawData(), picture.mediaType()));
        return new PdfPictureWatermark(handle.resourceName(), handle.width(), handle.height(), picture.width(), picture.height(),
                picture.offsetX() != null ? picture.offsetX().points() : 0, picture.offsetY() != null ? picture.offsetY().points() : 0);
    }

    private static void writeViewerFlag(PdfTokenWriter tokens, String name, PdfViewerPreferences preferences, PdfViewerPreferences flag) {
        if (preferences.has(flag)) {
            tokens.writeName(name);
            tokens.writeBoolean(true);
        }
    }

    private static void writePageLayout(PdfTokenWriter tokens, PdfPageLayout layout) {
        String name = switch (layout) {
            case SINGLE_PAGE -> "SinglePage";
            case ONE_COLUMN -> "OneColumn";
            case TWO_COLUMN_LEFT -> "TwoColumnLeft";
            case TWO_COLUMN_RIGHT -> "TwoColumnRight";
            case TWO_PAGE_LEFT -> "TwoPageLeft";
            case TWO_PAGE_RIGHT -> "TwoPageRight";
            default -> null;
        };
        if (name != null) {
            tokens.writeName("PageLayout");
            tokens.writeName(name);
        }
    }

    private static void writePageMode(PdfTokenWriter tokens, PdfPageMode mode) {
        String name = switch (mode) {
            case USE_OUTLINES -> "UseOutlines";
            case USE_THUMBNAILS -> "UseThumbs";
            case FULL_SCREEN -> "FullScreen";
            case USE_OPTIONAL_CONTENT -> "UseOC";
            case USE_ATTACHMENTS -> "UseAttachments";
            default -> null;
        };
        if (name != null) {
            tokens.writeName("PageMode");
            tokens.writeName(name);
        }
    }

    /**
     * The fonts of {@link PdfWriteOptions#fontCollection()} and {@link PdfWriteOptions#fonts()} that may be embedded. A
     * font whose license (OS/2 fsType) forbids embedding is left out; its text falls back to the standard fonts (or,
     * for PDF/A, is rejected). The writer reports such a font only when text asks for it ({@link PdfFontCatalog}), not
     * for every font of a directory.
     */
    static FontCollection resolveFonts(PdfWriteOptions options) {
        FontCollection fonts = mergeFonts(options);
        return fonts != null ? fonts.where(FontFace::canEmbed) : null;
    }

    /** Merges {@link PdfWriteOptions#fontCollection()} and {@link PdfWriteOptions#fonts()}. */
    static FontCollection mergeFonts(PdfWriteOptions options) {
        FontCollection fonts = options.fontCollection();
        if (options.fonts() != null && !options.fonts().isEmpty()) {
            if (fonts == null) {
                fonts = FontCollection.EMPTY;
            }
            for (Map.Entry<String, byte[]> entry : new TreeMap<>(options.fonts()).entrySet()) {
                Objects.requireNonNull(entry.getValue(), "options");
                if (fonts.contains(entry.getKey())) {
                    throw new DocumentValidationException("The font family '" + entry.getKey() + "' is specified in both Fonts and FontCollection.", "options");
                }
                // One file per family serves all styles (bold/italic synthetic).
                fonts = fonts.add(entry.getKey(), FontFace.load(entry.getValue()), false, false);
            }
        }
        return fonts;
    }
}
