package com.maganati.reglet.docx;

import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.Length;
import com.maganati.reglet.WriteOptions;
import com.maganati.reglet.fonts.FontCollection;
import java.util.Collection;
import java.util.Objects;

/** Options for the DOCX writer. Deliberately kept small and optional. */
public final class DocxWriteOptions extends WriteOptions<DocxWriteOptions> {
    /** Default options. */
    public static final DocxWriteOptions DEFAULT = new DocxWriteOptions();

    private DocumentTemplate template;
    private DocxProtection protection = DocxProtection.NONE;
    private String protectionPassword;
    private boolean autoHyphenation;
    private Length hyphenationZone;
    private DocxEncryptionOptions encryption;
    private DocxSignatureOptions signature;
    private FontCollection embeddedFonts;
    private Collection<String> editableRanges;
    private boolean flatOpc;

    /** Creates options with default values. */
    public DocxWriteOptions() {}

    /** Optional DOCX template. If set, the template's package is adopted, {@code word/document.xml} is patched and the placeholders are bound; styles of the template are preserved. */
    public DocumentTemplate template() {
        return template;
    }

    /** Returns a copy with {@link #template()} set. */
    public DocxWriteOptions withTemplate(DocumentTemplate value) {
        DocxWriteOptions copy = copy();
        copy.template = value;
        return copy;
    }

    /** Editing protection written as {@code w:documentProtection} (phase AD, AD03). This is protection without encryption. {@link DocxProtection#NONE} leaves an existing protection from a read source unchanged; {@link DocxProtection#REMOVE} removes it. */
    public DocxProtection protection() {
        return protection;
    }

    /** Returns a copy with {@link #protection()} set. */
    public DocxWriteOptions withProtection(DocxProtection value) {
        DocxWriteOptions copy = copy();
        copy.protection = Objects.requireNonNull(value, "protection");
        return copy;
    }

    /** Optional password of the editing protection (phase AD, AD03). The password is stored as a salted hash, never in clear text. */
    public String protectionPassword() {
        return protectionPassword;
    }

    /** Returns a copy with {@link #protectionPassword()} set. */
    public DocxWriteOptions withProtectionPassword(String value) {
        DocxWriteOptions copy = copy();
        copy.protectionPassword = value;
        return copy;
    }

    /** Enables the automatic hyphenation of Word (phase AJ, BJ01): the document is written with {@code w:autoHyphenation}. The library itself does not hyphenate the text of a DOCX. */
    public boolean autoHyphenation() {
        return autoHyphenation;
    }

    /** Returns a copy with {@link #autoHyphenation()} set. */
    public DocxWriteOptions withAutoHyphenation(boolean value) {
        DocxWriteOptions copy = copy();
        copy.autoHyphenation = value;
        return copy;
    }

    /** The distance between the word and the hyphen (phase AJ, BJ01); the default is the Word default of 0.25 inch. Only used with {@link #autoHyphenation()}. */
    public Length hyphenationZone() {
        return hyphenationZone;
    }

    /** Returns a copy with {@link #hyphenationZone()} set. */
    public DocxWriteOptions withHyphenationZone(Length value) {
        DocxWriteOptions copy = copy();
        copy.hyphenationZone = value;
        return copy;
    }

    /** Optional encryption of the package (OF-E01): the DOCX is wrapped in an ECMA-376 agile encrypted container and opens with the password only. */
    public DocxEncryptionOptions encryption() {
        return encryption;
    }

    /** Returns a copy with {@link #encryption()} set. */
    public DocxWriteOptions withEncryption(DocxEncryptionOptions value) {
        DocxWriteOptions copy = copy();
        copy.encryption = value;
        return copy;
    }

    /** Optional digital signature (OF-E02): the finished package gets an OPC signature part. With {@link #encryption()} the signature is added before the package is encrypted. */
    public DocxSignatureOptions signature() {
        return signature;
    }

    /** Returns a copy with {@link #signature()} set. */
    public DocxWriteOptions withSignature(DocxSignatureOptions value) {
        DocxWriteOptions copy = copy();
        copy.signature = value;
        return copy;
    }

    /** Fonts to embed in the file ({@code .odttf} with {@code w:embedTrueTypeFonts}). Fonts whose licence forbids embedding are skipped and reported. Not applied to a document that adopts a source package. */
    public FontCollection embeddedFonts() {
        return embeddedFonts;
    }

    /** Returns a copy with {@link #embeddedFonts()} set. */
    public DocxWriteOptions withEmbeddedFonts(FontCollection value) {
        DocxWriteOptions copy = copy();
        copy.embeddedFonts = value;
        return copy;
    }

    /** Names of bookmark ranges that stay editable for everyone while {@link #protection()} is on ({@code w:permStart}/{@code w:permEnd}). A name without a bookmark range is reported and ignored. */
    public Collection<String> editableRanges() {
        return editableRanges;
    }

    /** Returns a copy with {@link #editableRanges()} set. */
    public DocxWriteOptions withEditableRanges(Collection<String> value) {
        DocxWriteOptions copy = copy();
        copy.editableRanges = value == null ? null : java.util.List.copyOf(value);
        return copy;
    }

    /** Writes the package as one XML file (Flat OPC, Word's "Word XML Document", {@code .xml}; ADR-0053) instead of a ZIP package. Cannot be combined with {@link #encryption()} or {@link #signature()}. */
    public boolean flatOpc() {
        return flatOpc;
    }

    /** Returns a copy with {@link #flatOpc()} set. */
    public DocxWriteOptions withFlatOpc(boolean value) {
        DocxWriteOptions copy = copy();
        copy.flatOpc = value;
        return copy;
    }
}
