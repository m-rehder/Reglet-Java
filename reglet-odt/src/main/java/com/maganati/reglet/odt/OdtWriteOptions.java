package com.maganati.reglet.odt;

import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.WriteOptions;
import com.maganati.reglet.fonts.FontCollection;

/** Options for the ODT writer. Deliberately kept small and optional. */
public final class OdtWriteOptions extends WriteOptions<OdtWriteOptions> {
    /** The default options. */
    public static final OdtWriteOptions DEFAULT = new OdtWriteOptions();

    private DocumentTemplate template;
    private boolean autoHyphenation;
    private OdtEncryptionOptions encryption;
    private OdtSignatureOptions signature;
    private FontCollection embeddedFonts;

    /** Creates options with default values. */
    public OdtWriteOptions() {}

    /**
     * Optional ODT template. If set, the template's package is adopted, {@code content.xml} is patched and the
     * placeholders are bound; named styles and page design of the template are preserved.
     */
    public DocumentTemplate template() {
        return template;
    }

    /** Returns a copy with {@link #template()} set. */
    public OdtWriteOptions withTemplate(DocumentTemplate value) {
        OdtWriteOptions copy = copy();
        copy.template = value;
        return copy;
    }

    /**
     * Lets the target program hyphenate the words with its own dictionary ({@code fo:hyphenate="true"} on the default
     * paragraph style). The soft hyphens of the text remain break opportunities in any case.
     */
    public boolean autoHyphenation() {
        return autoHyphenation;
    }

    /** Returns a copy with {@link #autoHyphenation()} set. */
    public OdtWriteOptions withAutoHyphenation(boolean value) {
        OdtWriteOptions copy = copy();
        copy.autoHyphenation = value;
        return copy;
    }

    /**
     * Optional encryption of the package (OF-E05): every file entry except the {@code mimetype} and the manifest is
     * encrypted with AES-256-CBC and a password-derived key. The output is not deterministic (random salt and IV).
     * Encryption cannot be combined with a template.
     */
    public OdtEncryptionOptions encryption() {
        return encryption;
    }

    /** Returns a copy with {@link #encryption()} set. */
    public OdtWriteOptions withEncryption(OdtEncryptionOptions value) {
        OdtWriteOptions copy = copy();
        copy.encryption = value;
        return copy;
    }

    /**
     * Optional digital signature (OF-E05): the finished package gets {@code META-INF/documentsignatures.xml} with an
     * XML signature over its parts. With {@link #encryption()} the signature is added after encryption, so encrypted
     * parts are signed in their encrypted form and the signature file stays unencrypted.
     */
    public OdtSignatureOptions signature() {
        return signature;
    }

    /** Returns a copy with {@link #signature()} set. */
    public OdtWriteOptions withSignature(OdtSignatureOptions value) {
        OdtWriteOptions copy = copy();
        copy.signature = value;
        return copy;
    }

    /**
     * Fonts to embed in the file: every style of the families the document uses that this collection holds is written
     * to {@code Fonts/} and declared with {@code svg:font-face-uri}. Fonts whose licence forbids embedding are skipped
     * and reported.
     */
    public FontCollection embeddedFonts() {
        return embeddedFonts;
    }

    /** Returns a copy with {@link #embeddedFonts()} set. */
    public OdtWriteOptions withEmbeddedFonts(FontCollection value) {
        OdtWriteOptions copy = copy();
        copy.embeddedFonts = value;
        return copy;
    }
}
