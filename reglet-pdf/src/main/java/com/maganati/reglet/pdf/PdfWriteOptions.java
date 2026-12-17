package com.maganati.reglet.pdf;

import com.maganati.reglet.HyphenationPatterns;
import com.maganati.reglet.PageTemplate;
import com.maganati.reglet.WriteOptions;
import com.maganati.reglet.fonts.FontCollection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Options for the PDF writer. Deliberately kept small and optional. */
public final class PdfWriteOptions extends WriteOptions<PdfWriteOptions> {
    /** The default options. */
    public static final PdfWriteOptions DEFAULT = new PdfWriteOptions();

    private Map<String, byte[]> fonts;
    private FontCollection fontCollection;
    private PdfAConformance pdfA = PdfAConformance.NONE;
    private boolean pdfUA;
    private List<PdfAttachment> attachments;
    private byte[] iccProfile;
    private PageTemplate pageTemplate;
    private PdfEncryptionOptions encryption;
    private HyphenationPatterns hyphenation;
    private PdfSignatureOptions signature;
    private List<PdfAnnotation> annotations;
    private PdfCommentMode comments = PdfCommentMode.NONE;
    private PdfRevisionMode revisions = PdfRevisionMode.FINAL;
    private PdfViewerPreferences viewerPreferences = PdfViewerPreferences.NONE;
    private PdfPageLayout pageLayout = PdfPageLayout.DEFAULT;
    private PdfPageMode pageMode = PdfPageMode.DEFAULT;
    private boolean kerning = true;
    private boolean ligatures = true;

    /** Creates options with default values. */
    public PdfWriteOptions() {}

    /** Optional caller-provided TrueType fonts (font family → bytes), one file per family; bold and italic are synthetic. For real bold/italic files use {@link #fontCollection()}. */
    public Map<String, byte[]> fonts() {
        return fonts;
    }

    /** Returns a copy with {@link #fonts()} set. */
    public PdfWriteOptions withFonts(Map<String, byte[]> value) {
        PdfWriteOptions copy = copy();
        copy.fonts = value == null ? null : Map.copyOf(value);
        return copy;
    }

    /** Optional font collection with styles per family; only missing attributes are simulated. Merged with {@link #fonts()}; a family may appear in only one of the two. */
    public FontCollection fontCollection() {
        return fontCollection;
    }

    /** Returns a copy with {@link #fontCollection()} set. */
    public PdfWriteOptions withFontCollection(FontCollection value) {
        PdfWriteOptions copy = copy();
        copy.fontCollection = value;
        return copy;
    }

    /** Desired PDF/A conformance (phase R). Default: {@link PdfAConformance#NONE}. */
    public PdfAConformance pdfA() {
        return pdfA;
    }

    /** Returns a copy with {@link #pdfA()} set. */
    public PdfWriteOptions withPdfA(PdfAConformance value) {
        PdfWriteOptions copy = copy();
        copy.pdfA = Objects.requireNonNull(value, "pdfA");
        return copy;
    }

    /**
     * Claims PDF/UA-1 (ISO 14289-1) in the XMP metadata, which needs every font embedded: give the fonts in
     * {@link #fontCollection()} or {@link #fonts()}. Text in a standard font (Helvetica, Times, Courier), which cannot be
     * embedded, leaves the claim out with a warning. Warns about a missing title or language and images without alternative
     * text. Default: {@code false}.
     */
    public boolean pdfUA() {
        return pdfUA;
    }

    /** Returns a copy with {@link #pdfUA()} set. */
    public PdfWriteOptions withPdfUA(boolean value) {
        PdfWriteOptions copy = copy();
        copy.pdfUA = value;
        return copy;
    }

    /** Optional attachments (phase R, R03); they require PDF/A-3 (or no PDF/A). */
    public List<PdfAttachment> attachments() {
        return attachments;
    }

    /** Returns a copy with {@link #attachments()} set. */
    public PdfWriteOptions withAttachments(List<PdfAttachment> value) {
        PdfWriteOptions copy = copy();
        copy.attachments = value == null ? null : List.copyOf(value);
        return copy;
    }

    /** Optional ICC output profile for PDF/A; without it a minimal sRGB profile is used. */
    public byte[] iccProfile() {
        return iccProfile;
    }

    /** Returns a copy with {@link #iccProfile()} set. */
    public PdfWriteOptions withIccProfile(byte[] value) {
        PdfWriteOptions copy = copy();
        copy.iccProfile = value;
        return copy;
    }

    /** Optional page template (phase S, S04): headers/footers, watermark and page frame. */
    public PageTemplate pageTemplate() {
        return pageTemplate;
    }

    /** Returns a copy with {@link #pageTemplate()} set. */
    public PdfWriteOptions withPageTemplate(PageTemplate value) {
        PdfWriteOptions copy = copy();
        copy.pageTemplate = value;
        return copy;
    }

    /** Optional encryption (AES-256, R6). The output is not deterministic; cannot be combined with PDF/A. */
    public PdfEncryptionOptions encryption() {
        return encryption;
    }

    /** Returns a copy with {@link #encryption()} set. */
    public PdfWriteOptions withEncryption(PdfEncryptionOptions value) {
        PdfWriteOptions copy = copy();
        copy.encryption = value;
        return copy;
    }

    /** Optional hyphenation patterns; without them only soft hyphens (U+00AD) are break opportunities. */
    public HyphenationPatterns hyphenation() {
        return hyphenation;
    }

    /** Returns a copy with {@link #hyphenation()} set. */
    public PdfWriteOptions withHyphenation(HyphenationPatterns value) {
        PdfWriteOptions copy = copy();
        copy.hyphenation = value;
        return copy;
    }

    /** Optional digital signature (detached CMS SignedData); a signed document is built in memory and cannot be encrypted. */
    public PdfSignatureOptions signature() {
        return signature;
    }

    /** Returns a copy with {@link #signature()} set. */
    public PdfWriteOptions withSignature(PdfSignatureOptions value) {
        PdfWriteOptions copy = copy();
        copy.signature = value;
        return copy;
    }

    /** Optional non-link annotations (OF-F01); an annotation whose page does not exist is reported and skipped. */
    public List<PdfAnnotation> annotations() {
        return annotations;
    }

    /** Returns a copy with {@link #annotations()} set. */
    public PdfWriteOptions withAnnotations(List<PdfAnnotation> value) {
        PdfWriteOptions copy = copy();
        copy.annotations = value == null ? null : List.copyOf(value);
        return copy;
    }

    /** How the comments of the document are written (ADR-0026). */
    public PdfCommentMode comments() {
        return comments;
    }

    /** Returns a copy with {@link #comments()} set. */
    public PdfWriteOptions withComments(PdfCommentMode value) {
        PdfWriteOptions copy = copy();
        copy.comments = Objects.requireNonNull(value, "comments");
        return copy;
    }

    /** Which state of the tracked changes the PDF shows (ADR-0027). */
    public PdfRevisionMode revisions() {
        return revisions;
    }

    /** Returns a copy with {@link #revisions()} set. */
    public PdfWriteOptions withRevisions(PdfRevisionMode value) {
        PdfWriteOptions copy = copy();
        copy.revisions = Objects.requireNonNull(value, "revisions");
        return copy;
    }

    /** Window flags of the viewer ({@code /ViewerPreferences}, OF-F02). */
    public PdfViewerPreferences viewerPreferences() {
        return viewerPreferences;
    }

    /** Returns a copy with {@link #viewerPreferences()} set. */
    public PdfWriteOptions withViewerPreferences(PdfViewerPreferences value) {
        PdfWriteOptions copy = copy();
        copy.viewerPreferences = Objects.requireNonNull(value, "viewerPreferences");
        return copy;
    }

    /** Page layout of the viewer ({@code /PageLayout}); {@link PdfPageLayout#DEFAULT} writes nothing. */
    public PdfPageLayout pageLayout() {
        return pageLayout;
    }

    /** Returns a copy with {@link #pageLayout()} set. */
    public PdfWriteOptions withPageLayout(PdfPageLayout value) {
        PdfWriteOptions copy = copy();
        copy.pageLayout = Objects.requireNonNull(value, "pageLayout");
        return copy;
    }

    /** Mode the viewer opens the document in ({@code /PageMode}); {@link PdfPageMode#DEFAULT} writes nothing. */
    public PdfPageMode pageMode() {
        return pageMode;
    }

    /** Returns a copy with {@link #pageMode()} set. */
    public PdfWriteOptions withPageMode(PdfPageMode value) {
        PdfWriteOptions copy = copy();
        copy.pageMode = Objects.requireNonNull(value, "pageMode");
        return copy;
    }

    /** Applies the embedded fonts' kerning (OpenType {@code kern}); true by default. */
    public boolean kerning() {
        return kerning;
    }

    /** Returns a copy with {@link #kerning()} set. */
    public PdfWriteOptions withKerning(boolean value) {
        PdfWriteOptions copy = copy();
        copy.kerning = value;
        return copy;
    }

    /** Applies the embedded fonts' standard ligatures (OpenType {@code liga}); the forms Arabic requires stay. */
    public boolean ligatures() {
        return ligatures;
    }

    /** Returns a copy with {@link #ligatures()} set. */
    public PdfWriteOptions withLigatures(boolean value) {
        PdfWriteOptions copy = copy();
        copy.ligatures = value;
        return copy;
    }

}
