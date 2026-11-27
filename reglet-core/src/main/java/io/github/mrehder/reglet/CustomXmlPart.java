package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;
import io.github.mrehder.reglet.internal.xml.XmlException;
import io.github.mrehder.reglet.internal.xml.XmlParser;
import java.util.Objects;
import java.util.regex.Pattern;

/** An application-defined XML document that travels with the document (DOCX {@code customXml/itemN.xml}, for example the data that content controls are bound to). Only DOCX stores it; ODT and PDF ignore it. */
public final class CustomXmlPart implements Cloneable {
    private String itemId;

    // .NET Guid.TryParse formats N, D, B and P.
    private static final Pattern GUID = Pattern.compile(
        "[0-9A-Fa-f]{32}|[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}"
        + "|\\{[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}}"
        + "|\\([0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}\\)");

    private final String xml;

    /**
     * Creates a part from its XML text.
     *
     * @throws IllegalArgumentException the text is empty or not a well-formed document
     */
    public CustomXmlPart(String xml) {
        Guard.notBlank(xml, "xml");
        try {
            // Same rules as every foreign XML part: no DTD, bounded depth (the reader passes file content here).
            XmlParser.parse(xml, true, true);
        } catch (XmlException exception) {
            throw new IllegalArgumentException("The custom XML part is not well-formed: " + exception.getMessage(), exception);
        }
        this.xml = xml;
    }

    /** The XML text of the part; a well-formed document. */
    public String xml() {
        return xml;
    }

    /** The store item id (a GUID such as {@code {1B3C...}}); null derives a stable one from the content. */
    public String itemId() {
        return itemId;
    }

    /** Returns a copy with {@link #itemId()} set. */
    public CustomXmlPart withItemId(String value) {
        if (value != null && !GUID.matcher(value.strip()).matches()) {
            throw new IllegalArgumentException("The item id must be a GUID.");
        }
        CustomXmlPart copy = copy();
        copy.itemId = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof CustomXmlPart other && xml.equals(other.xml) && Objects.equals(itemId, other.itemId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(xml, itemId);
    }

    private CustomXmlPart copy() {
        try {
            return (CustomXmlPart) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
