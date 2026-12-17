package com.maganati.reglet.internal.xml;

import java.io.OutputStream;

/** A document (C# {@code XDocument}). Internal API. */
public final class XDocument extends XContainer {
    private XDeclaration declaration;

    /** Creates a document with content. */
    public XDocument(Object... content) {
        add(content);
    }

    /** Creates a document with a declaration and content. */
    public XDocument(XDeclaration declaration, Object... content) {
        this.declaration = declaration;
        add(content);
    }

    /** Parses a document; insignificant whitespace is dropped ({@code XDocument.Parse}). */
    public static XDocument parse(String xml) {
        return XmlParser.parse(xml, false, false);
    }

    /** Parses a document ({@code XDocument.Parse(xml, options)}). */
    public static XDocument parse(String xml, boolean preserveWhitespace) {
        return XmlParser.parse(xml, preserveWhitespace, false);
    }

    /** The root element, or null. */
    public XElement root() {
        for (XNode node : nodes) {
            if (node instanceof XElement element) {
                return element;
            }
        }
        return null;
    }

    /** The declaration, or null. */
    public XDeclaration declaration() {
        return declaration;
    }

    /** Replaces the declaration. */
    public void setDeclaration(XDeclaration declaration) {
        this.declaration = declaration;
    }

    @Override
    XNode cloneNode() {
        XDocument copy = new XDocument(declaration);
        for (XNode node : nodes) {
            copy.add(node.cloneNode());
        }
        return copy;
    }

    /**
     * Writes the document ({@code WriteTo}): the declaration with the standalone value of
     * {@link #declaration()}, then the nodes.
     */
    @Override
    public void writeTo(XmlWriter writer) {
        String standalone = declaration == null ? null : declaration.standalone();
        if ("yes".equals(standalone) || "no".equals(standalone)) {
            writer.writeStartDocument("yes".equals(standalone));
        } else {
            writer.writeStartDocument();
        }
        for (XNode node : nodes) {
            node.writeTo(writer);
        }
        writer.writeEndDocument();
    }

    /** Saves as UTF-8 with declaration and without formatting ({@code Save(stream, DisableFormatting)}). */
    public void save(OutputStream output) {
        try (XmlWriter writer = new XmlWriter(output, false)) {
            writeTo(writer);
        }
    }

    /** Saves like {@link #save}, with carriage returns kept as {@code &#xD;}. */
    public byte[] toBytes() {
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        try (XmlWriter writer = new XmlWriter(output, false).entitizeNewLines()) {
            writeTo(writer);
        }
        return output.toByteArray();
    }

    /** The XML of the nodes without declaration, as .NET {@code ToString} does. */
    @Override
    public String toString() {
        java.io.StringWriter target = new java.io.StringWriter();
        try (XmlWriter writer = new XmlWriter(target, true)) {
            for (XNode node : nodes) {
                node.writeTo(writer);
            }
        }
        return target.toString();
    }
}
