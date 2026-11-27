package io.github.mrehder.reglet.internal.xml;

import java.util.Objects;

/** A comment (C# {@code XComment}). Internal API. */
public final class XComment extends XNode {
    private final String value;

    /** Creates a comment. */
    public XComment(String value) {
        this.value = Objects.requireNonNull(value, "value");
    }

    /** The comment text. */
    public String value() {
        return value;
    }

    @Override
    XNode cloneNode() {
        return new XComment(value);
    }

    @Override
    public void writeTo(XmlWriter writer) {
        writer.writeComment(value);
    }
}
