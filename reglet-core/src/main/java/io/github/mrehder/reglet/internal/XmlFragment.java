package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.internal.xml.XElement;
import io.github.mrehder.reglet.internal.xml.XNode;
import io.github.mrehder.reglet.internal.xml.XmlWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.function.Consumer;

/**
 * Creates an XML fragment via an {@link XmlWriter} and reads it back as nodes. The generated elements
 * carry the WordprocessingML or ODF namespaces. Internal API.
 */
public final class XmlFragment {
    /** A namespace prefix declared on the wrapper. */
    public record Namespace(String prefix, String uri) {}

    private XmlFragment() {}

    /** Writes the fragment and returns the topmost nodes (texts and elements); the prefixes are declared on a wrapper. */
    public static List<XNode> write(Consumer<XmlWriter> write, Namespace... namespaces) {
        StringWriter builder = new StringWriter();
        try (XmlWriter writer = new XmlWriter(builder, true)) {
            write.accept(writer);
        }
        if (builder.getBuffer().isEmpty()) {
            return List.of();
        }
        StringBuilder wrapper = new StringBuilder("<root");
        for (Namespace namespace : namespaces) {
            wrapper.append(" xmlns:").append(namespace.prefix()).append("=\"").append(namespace.uri()).append('"');
        }
        wrapper.append('>').append(builder).append("</root>");
        return XElement.parse(wrapper.toString()).nodes();
    }
}
