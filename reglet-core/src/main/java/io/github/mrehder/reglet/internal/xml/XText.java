package io.github.mrehder.reglet.internal.xml;

import java.util.Objects;

/** A text node (C# {@code XText}). Internal API. */
public class XText extends XNode {
    String value;

    /** Creates a text node. */
    public XText(String value) {
        this.value = Objects.requireNonNull(value, "value");
    }

    /** The text. */
    public String value() {
        return value;
    }

    /** Replaces the text. */
    public void setValue(String value) {
        this.value = Objects.requireNonNull(value, "value");
    }

    @Override
    XNode cloneNode() {
        return new XText(value);
    }

    @Override
    public void writeTo(XmlWriter writer) {
        writer.writeString(value);
    }
}
