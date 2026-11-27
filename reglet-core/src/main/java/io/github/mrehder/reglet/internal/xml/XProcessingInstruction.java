package io.github.mrehder.reglet.internal.xml;

import java.util.Objects;

/** A processing instruction (C# {@code XProcessingInstruction}). Internal API. */
public final class XProcessingInstruction extends XNode {
    private final String target;
    private final String data;

    /** Creates a processing instruction. */
    public XProcessingInstruction(String target, String data) {
        this.target = Objects.requireNonNull(target, "target");
        this.data = Objects.requireNonNull(data, "data");
    }

    /** The target. */
    public String target() {
        return target;
    }

    /** The data. */
    public String data() {
        return data;
    }

    @Override
    XNode cloneNode() {
        return new XProcessingInstruction(target, data);
    }

    @Override
    public void writeTo(XmlWriter writer) {
        writer.writeProcessingInstruction(target, data);
    }
}
