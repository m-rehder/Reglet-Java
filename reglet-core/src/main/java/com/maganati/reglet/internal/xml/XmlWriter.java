package com.maganati.reglet.internal.xml;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A streaming XML writer whose output is byte-identical to .NET {@code XmlWriter.Create} with
 * {@code Indent = false}, UTF-8 without BOM and {@code NewLineHandling.Replace} on Unix: the declaration
 * is {@code <?xml version="1.0" encoding="utf-8"?>}, empty elements are {@code <a />}, text escapes
 * {@code & < >}, attributes also {@code " \t \n \r}, line breaks in text become {@code \n}, and namespace
 * declarations that the writer adds come after the written attributes, last added first. Invalid XML
 * characters throw {@link IllegalArgumentException}. Internal API.
 */
public class XmlWriter implements AutoCloseable {
    private static final String XML_NS = "http://www.w3.org/XML/1998/namespace";
    private static final String XMLNS_NS = "http://www.w3.org/2000/xmlns/";

    private enum Kind { WRITTEN, NEED_TO_WRITE, IMPLIED }

    private static final class Binding {
        final String prefix;
        final String ns;
        Kind kind;

        Binding(String prefix, String ns, Kind kind) {
            this.prefix = prefix;
            this.ns = ns;
            this.kind = kind;
        }
    }

    private record Element(String qualifiedName, int bindingStart) {}

    private final Writer out;
    private final boolean omitXmlDeclaration;
    private final List<Binding> bindings = new ArrayList<>();
    private final List<Element> elements = new ArrayList<>();
    // .NET counts three predefined namespace entries; generated prefixes are "p" + (top index - 2).
    private int nsTop = 2;
    private boolean declarationDone;
    private boolean startTagOpen;
    private boolean entitizeNewLines;

    /** Writes UTF-8 to the stream; the stream is not closed by {@link #close()}. */
    public XmlWriter(OutputStream output, boolean omitXmlDeclaration) {
        this(new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8)), omitXmlDeclaration);
    }

    /** Writes characters to the writer; the writer is not closed by {@link #close()}. */
    public XmlWriter(Writer output, boolean omitXmlDeclaration) {
        this.out = Objects.requireNonNull(output, "output");
        this.omitXmlDeclaration = omitXmlDeclaration;
        bindings.add(new Binding("xmlns", XMLNS_NS, Kind.IMPLIED));
        bindings.add(new Binding("xml", XML_NS, Kind.IMPLIED));
        bindings.add(new Binding("", "", Kind.IMPLIED));
    }

    /** Keeps a carriage return in text as {@code &#xD;} ({@code NewLineHandling.Entitize}) instead of a line feed. */
    public XmlWriter entitizeNewLines() {
        entitizeNewLines = true;
        return this;
    }

    /** {@code WriteStartDocument()}. */
    public void writeStartDocument() {
        writeDeclaration(null);
    }

    /** {@code WriteStartDocument(standalone)}. */
    public void writeStartDocument(boolean standalone) {
        writeDeclaration(standalone);
    }

    private void writeDeclaration(Boolean standalone) {
        if (declarationDone) {
            throw new IllegalStateException("The XML declaration was already written.");
        }
        declarationDone = true;
        if (!omitXmlDeclaration) {
            raw("<?xml version=\"1.0\" encoding=\"utf-8\"");
            if (standalone != null) {
                raw(standalone ? " standalone=\"yes\"" : " standalone=\"no\"");
            }
            raw("?>");
        }
    }

    /** {@code WriteStartElement(localName)}: the element stays in the current default namespace. */
    public void writeStartElement(String localName) {
        writeStartElement(null, localName, null);
    }

    /** {@code WriteStartElement(localName, ns)}. */
    public void writeStartElement(String localName, String ns) {
        writeStartElement(null, localName, ns);
    }

    /** {@code WriteStartElement(prefix, localName, ns)}. */
    public void writeStartElement(String prefix, String localName, String ns) {
        Objects.requireNonNull(localName, "localName");
        autoDeclaration();
        closeStartTag();
        int start = bindings.size();
        if (ns == null) {
            prefix = prefix == null ? "" : prefix;
            ns = lookupNamespace(prefix);
            if (ns == null) {
                throw new IllegalArgumentException("The prefix '" + prefix + "' is not defined.");
            }
            push(prefix, ns, Kind.IMPLIED);
        } else {
            if (prefix == null) {
                String found = lookupPrefix(ns);
                prefix = found != null ? found : "";
            }
            push(prefix, ns, ns.equals(lookupNamespace(prefix)) ? Kind.IMPLIED : Kind.NEED_TO_WRITE);
        }
        String name = prefix.isEmpty() ? localName : prefix + ":" + localName;
        elements.add(new Element(name, start));
        raw("<");
        raw(name);
        startTagOpen = true;
    }

    /** {@code WriteAttributeString(localName, value)}. */
    public void writeAttributeString(String localName, String value) {
        writeAttributeString(null, localName, null, value);
    }

    /** {@code WriteAttributeString(localName, ns, value)}. */
    public void writeAttributeString(String localName, String ns, String value) {
        writeAttributeString(null, localName, ns, value);
    }

    /** {@code WriteAttributeString(prefix, localName, ns, value)}, including {@code xmlns} declarations. */
    public void writeAttributeString(String prefix, String localName, String ns, String value) {
        Objects.requireNonNull(localName, "localName");
        if (!startTagOpen) {
            throw new IllegalStateException("An attribute must follow a start element.");
        }
        value = value == null ? "" : value;
        String name;
        if ("xmlns".equals(prefix) || (prefix == null && "xmlns".equals(localName) && (ns == null || ns.isEmpty() || XMLNS_NS.equals(ns)))
            || XMLNS_NS.equals(ns)) {
            String declared = "xmlns".equals(localName) && !"xmlns".equals(prefix) ? "" : localName;
            declareExplicit(declared, value);
            name = declared.isEmpty() ? "xmlns" : "xmlns:" + declared;
        } else if (ns == null || ns.isEmpty()) {
            if (prefix != null && !prefix.isEmpty()) {
                String bound = lookupNamespace(prefix);
                if (bound == null) {
                    throw new IllegalArgumentException("The prefix '" + prefix + "' is not defined.");
                }
            }
            name = prefix == null || prefix.isEmpty() ? localName : prefix + ":" + localName;
        } else if (XML_NS.equals(ns) || "xml".equals(prefix)) {
            name = "xml:" + localName;
        } else {
            if (prefix == null || prefix.isEmpty()) {
                prefix = lookupAttributePrefix(ns);
                if (prefix == null) {
                    prefix = generatePrefix();
                    push(prefix, ns, Kind.NEED_TO_WRITE);
                }
            } else if (!ns.equals(lookupNamespace(prefix))) {
                push(prefix, ns, Kind.NEED_TO_WRITE);
            }
            name = prefix + ":" + localName;
        }
        raw(" ");
        raw(name);
        raw("=\"");
        escape(value, true);
        raw("\"");
    }

    /** {@code WriteString(text)}. */
    public void writeString(String text) {
        if (text == null || text.isEmpty()) {
            closeStartTag();
            return;
        }
        closeStartTag();
        escape(text, false);
    }

    /** {@code WriteElementString(localName, value)}. */
    public void writeElementString(String localName, String value) {
        writeElementString(null, localName, null, value);
    }

    /** {@code WriteElementString(localName, ns, value)}. */
    public void writeElementString(String localName, String ns, String value) {
        writeElementString(null, localName, ns, value);
    }

    /** {@code WriteElementString(prefix, localName, ns, value)}. */
    public void writeElementString(String prefix, String localName, String ns, String value) {
        writeStartElement(prefix, localName, ns);
        if (value != null && !value.isEmpty()) {
            writeString(value);
        }
        writeEndElement();
    }

    /** {@code WriteCData(text)}; {@code ]]>} in the text splits the section, as in .NET. */
    public void writeCData(String text) {
        autoDeclaration();
        closeStartTag();
        String value = text == null ? "" : text;
        raw("<![CDATA[");
        raw(value.replace("]]>", "]]]]><![CDATA[>"));
        raw("]]>");
    }

    /** {@code WriteComment(text)}. */
    public void writeComment(String text) {
        autoDeclaration();
        closeStartTag();
        String value = text == null ? "" : text;
        if (value.contains("--") || value.endsWith("-")) {
            // .NET inserts a space to keep the comment well-formed.
            value = value.replace("--", "- -");
            if (value.endsWith("-")) {
                value += " ";
            }
        }
        raw("<!--");
        raw(value);
        raw("-->");
    }

    /** {@code WriteProcessingInstruction(name, text)}. */
    public void writeProcessingInstruction(String name, String text) {
        autoDeclaration();
        closeStartTag();
        raw("<?");
        raw(name);
        if (text != null && !text.isEmpty()) {
            raw(" ");
            raw(text.replace("?>", "? >"));
        }
        raw("?>");
    }

    /** {@code WriteRaw(data)}: writes the text unchanged. */
    public void writeRaw(String data) {
        autoDeclaration();
        closeStartTag();
        raw(data);
    }

    /** {@code WriteEndElement()}: an element without content is closed as {@code <a />}. */
    public void writeEndElement() {
        endElement(false);
    }

    /** {@code WriteFullEndElement()}: always writes an end tag. */
    public void writeFullEndElement() {
        endElement(true);
    }

    private void endElement(boolean full) {
        if (elements.isEmpty()) {
            throw new IllegalStateException("There is no open element.");
        }
        Element element = elements.remove(elements.size() - 1);
        if (startTagOpen && !full) {
            writeDeclarations(element);
            raw(" />");
            startTagOpen = false;
        } else {
            closeStartTag(element);
            raw("</");
            raw(element.qualifiedName());
            raw(">");
        }
        while (bindings.size() > element.bindingStart()) {
            bindings.remove(bindings.size() - 1);
            nsTop--;
        }
    }

    /** {@code WriteEndDocument()}: closes all open elements. */
    public void writeEndDocument() {
        while (!elements.isEmpty()) {
            writeEndElement();
        }
    }

    /** The prefix bound to the namespace, or null. */
    public String lookupPrefix(String ns) {
        for (int i = bindings.size() - 1; i >= 0; i--) {
            Binding binding = bindings.get(i);
            if (binding.ns.equals(ns) && ns.equals(lookupNamespace(binding.prefix))) {
                return binding.prefix;
            }
        }
        return null;
    }

    /** Flushes the underlying writer. */
    public void flush() {
        try {
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Closes open elements and flushes; the target is not closed. */
    @Override
    public void close() {
        if (!elements.isEmpty()) {
            writeEndDocument();
        }
        closeStartTag();
        flush();
    }

    private String lookupNamespace(String prefix) {
        for (int i = bindings.size() - 1; i >= 0; i--) {
            if (bindings.get(i).prefix.equals(prefix)) {
                return bindings.get(i).ns;
            }
        }
        return null;
    }

    private String lookupAttributePrefix(String ns) {
        for (int i = bindings.size() - 1; i >= 0; i--) {
            Binding binding = bindings.get(i);
            if (!binding.prefix.isEmpty() && binding.ns.equals(ns) && ns.equals(lookupNamespace(binding.prefix))) {
                return binding.prefix;
            }
        }
        return null;
    }

    private String generatePrefix() {
        String prefix = "p" + (nsTop - 2);
        if (lookupNamespace(prefix) == null) {
            return prefix;
        }
        int i = 0;
        String candidate;
        do {
            candidate = prefix + i++;
        } while (lookupNamespace(candidate) != null);
        return candidate;
    }

    private void push(String prefix, String ns, Kind kind) {
        bindings.add(new Binding(prefix, ns, kind));
        nsTop++;
    }

    private void declareExplicit(String prefix, String ns) {
        int start = elements.get(elements.size() - 1).bindingStart();
        for (int i = bindings.size() - 1; i >= start; i--) {
            Binding binding = bindings.get(i);
            if (binding.prefix.equals(prefix)) {
                if (!binding.ns.equals(ns)) {
                    throw new IllegalArgumentException("The prefix '" + prefix + "' cannot be redefined within the same start element.");
                }
                binding.kind = Kind.WRITTEN;
                return;
            }
        }
        push(prefix, ns, Kind.WRITTEN);
    }

    private void autoDeclaration() {
        if (!declarationDone) {
            declarationDone = true;
            if (!omitXmlDeclaration) {
                raw("<?xml version=\"1.0\" encoding=\"utf-8\"?>");
            }
        }
    }

    private void closeStartTag() {
        if (startTagOpen) {
            closeStartTag(elements.get(elements.size() - 1));
        }
    }

    private void closeStartTag(Element element) {
        if (startTagOpen) {
            writeDeclarations(element);
            raw(">");
            startTagOpen = false;
        }
    }

    private void writeDeclarations(Element element) {
        for (int i = bindings.size() - 1; i >= element.bindingStart(); i--) {
            Binding binding = bindings.get(i);
            if (binding.kind == Kind.NEED_TO_WRITE) {
                raw(binding.prefix.isEmpty() ? " xmlns=\"" : " xmlns:" + binding.prefix + "=\"");
                escape(binding.ns, true);
                raw("\"");
                binding.kind = Kind.WRITTEN;
            }
        }
    }

    private void escape(String text, boolean attribute) {
        int length = text.length();
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> raw("&amp;");
                case '<' -> raw("&lt;");
                case '>' -> raw("&gt;");
                case '"' -> raw(attribute ? "&quot;" : "\"");
                case '\t' -> raw(attribute ? "&#x9;" : "\t");
                case '\n' -> raw(attribute ? "&#xA;" : "\n");
                case '\r' -> {
                    if (attribute || entitizeNewLines) {
                        raw("&#xD;");
                    } else {
                        raw("\n");
                        if (i + 1 < length && text.charAt(i + 1) == '\n') {
                            i++;
                        }
                    }
                }
                default -> {
                    if (Character.isHighSurrogate(c) && i + 1 < length && Character.isLowSurrogate(text.charAt(i + 1))) {
                        rawChar(c);
                        rawChar(text.charAt(++i));
                    } else if (c < 0x20 || (c >= 0xD800 && c <= 0xDFFF) || c == 0xFFFE || c == 0xFFFF) {
                        throw new IllegalArgumentException(String.format("'%c', hexadecimal value 0x%02X, is an invalid character.", c, (int) c));
                    } else {
                        rawChar(c);
                    }
                }
            }
        }
    }

    private void raw(String text) {
        try {
            out.write(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void rawChar(char c) {
        try {
            out.write(c);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
