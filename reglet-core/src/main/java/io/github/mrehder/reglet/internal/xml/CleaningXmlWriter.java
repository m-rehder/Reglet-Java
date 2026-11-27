package io.github.mrehder.reglet.internal.xml;

import io.github.mrehder.reglet.InvalidXmlCharacterBehavior;
import io.github.mrehder.reglet.internal.XmlText;
import java.io.OutputStream;
import java.io.Writer;

/**
 * An {@link XmlWriter} that cleans every text and attribute value for XML 1.0 ({@link XmlText#clean}),
 * so a character that is not allowed in XML follows {@link InvalidXmlCharacterBehavior} in names, field
 * codes and languages as well, instead of failing the whole document where a writer forgot to clean.
 * Internal API.
 */
public final class CleaningXmlWriter extends XmlWriter {
    private final InvalidXmlCharacterBehavior behavior;

    public CleaningXmlWriter(OutputStream output, boolean omitXmlDeclaration, InvalidXmlCharacterBehavior behavior) {
        super(output, omitXmlDeclaration);
        this.behavior = behavior;
    }

    public CleaningXmlWriter(Writer output, boolean omitXmlDeclaration, InvalidXmlCharacterBehavior behavior) {
        super(output, omitXmlDeclaration);
        this.behavior = behavior;
    }

    private String clean(String text) {
        return text == null ? "" : XmlText.clean(text, behavior);
    }

    @Override
    public void writeString(String text) {
        super.writeString(clean(text));
    }

    @Override
    public void writeAttributeString(String prefix, String localName, String ns, String value) {
        super.writeAttributeString(prefix, localName, ns, clean(value));
    }

    @Override
    public void writeCData(String text) {
        super.writeCData(clean(text));
    }

    @Override
    public void writeComment(String text) {
        super.writeComment(clean(text));
    }

    @Override
    public void writeProcessingInstruction(String name, String text) {
        super.writeProcessingInstruction(name, clean(text));
    }
}
