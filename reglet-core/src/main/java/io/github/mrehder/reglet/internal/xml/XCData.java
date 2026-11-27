package io.github.mrehder.reglet.internal.xml;

/** A CDATA section (C# {@code XCData}). Internal API. */
public final class XCData extends XText {
    /** Creates a CDATA section. */
    public XCData(String value) {
        super(value);
    }

    @Override
    XNode cloneNode() {
        return new XCData(value);
    }

    @Override
    public void writeTo(XmlWriter writer) {
        writer.writeCData(value);
    }
}
