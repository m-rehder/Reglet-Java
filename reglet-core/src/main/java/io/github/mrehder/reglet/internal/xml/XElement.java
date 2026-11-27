package io.github.mrehder.reglet.internal.xml;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/** An element (C# {@code XElement}). Internal API. */
public final class XElement extends XContainer {
    private XName name;
    final List<XAttribute> attributes = new ArrayList<>();
    // .NET distinguishes <a /> (no content) from <a></a> (empty text content).
    private boolean emptyContent = true;

    /** Creates an element with content (nodes, attributes, text, collections). */
    public XElement(XName name, Object... content) {
        this.name = Objects.requireNonNull(name, "name");
        add(content);
    }

    /** A deep copy ({@code new XElement(other)}). */
    public XElement(XElement other) {
        this.name = other.name;
        for (XAttribute attribute : other.attributes) {
            addAttribute(new XAttribute(attribute.name(), attribute.value()));
        }
        for (XNode node : other.nodes) {
            XNode copy = node.cloneNode();
            copy.parent = this;
            nodes.add(copy);
        }
        emptyContent = other.emptyContent;
        line = other.line;
        column = other.column;
    }

    /** Parses an element; insignificant whitespace is dropped ({@code XElement.Parse}). */
    public static XElement parse(String xml) {
        return XmlParser.parse(xml, false, false).root();
    }

    /** Parses an element ({@code XElement.Parse(xml, options)}). */
    public static XElement parse(String xml, boolean preserveWhitespace) {
        return XmlParser.parse(xml, preserveWhitespace, false).root();
    }

    /** The name. */
    public XName name() {
        return name;
    }

    /** Renames the element. */
    public void setName(XName name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    /** Whether the element has no content at all ({@code <a />}). */
    public boolean isEmpty() {
        return nodes.isEmpty() && emptyContent;
    }

    /** Whether the element has child elements. */
    public boolean hasElements() {
        for (XNode node : nodes) {
            if (node instanceof XElement) {
                return true;
            }
        }
        return false;
    }

    /** Whether the element has attributes. */
    public boolean hasAttributes() {
        return !attributes.isEmpty();
    }

    /** The concatenated text of all descendants ({@code Value}). */
    public String value() {
        if (nodes.size() == 1 && nodes.get(0) instanceof XText text) {
            return text.value;
        }
        StringBuilder builder = new StringBuilder();
        appendText(this, builder);
        return builder.toString();
    }

    /** Replaces the content with text ({@code Value = …}); an empty string gives {@code <a></a>}. */
    public void setValue(Object value) {
        removeNodes();
        String text = stringOf(Objects.requireNonNull(value, "value"));
        if (text.isEmpty()) {
            emptyContent = false;
        } else {
            add(text);
        }
    }

    /** The attributes in document order (a snapshot). */
    public List<XAttribute> attributes() {
        return new ArrayList<>(attributes);
    }

    /** The attribute with the name, or null. */
    public XAttribute attribute(XName name) {
        for (XAttribute attribute : attributes) {
            if (attribute.name() == name) {
                return attribute;
            }
        }
        return null;
    }

    /** The value of the attribute with the name, or null ({@code (string?)e.Attribute(n)}). */
    public String attributeValue(XName name) {
        XAttribute attribute = attribute(name);
        return attribute == null ? null : attribute.value();
    }

    /** Sets, replaces or (with null) removes an attribute ({@code SetAttributeValue}). */
    public void setAttributeValue(XName name, Object value) {
        XAttribute attribute = attribute(name);
        if (value == null) {
            if (attribute != null) {
                attribute.remove();
            }
        } else if (attribute != null) {
            attribute.setValue(value);
        } else {
            addAttribute(new XAttribute(name, value));
        }
    }

    /** Sets, replaces or (with null) removes a child element with text ({@code SetElementValue}). */
    public void setElementValue(XName name, Object value) {
        XElement child = element(name);
        if (value == null) {
            if (child != null) {
                child.remove();
            }
        } else if (child != null) {
            child.setValue(value);
        } else {
            add(new XElement(name, stringOf(value)));
        }
    }

    /** Removes all attributes. */
    public void removeAttributes() {
        for (XAttribute attribute : attributes) {
            attribute.parent = null;
        }
        attributes.clear();
    }

    /** Removes all attributes and child nodes ({@code RemoveAll}). */
    public void removeAll() {
        removeAttributes();
        removeNodes();
    }

    /** This element and its descendant elements. */
    public List<XElement> descendantsAndSelf() {
        List<XElement> result = new ArrayList<>();
        result.add(this);
        result.addAll(descendants());
        return result;
    }

    /** This element and its descendant elements with the name. */
    public List<XElement> descendantsAndSelf(XName name) {
        List<XElement> result = new ArrayList<>();
        if (this.name == name) {
            result.add(this);
        }
        result.addAll(descendants(name));
        return result;
    }

    /** This element and its ancestors, nearest first. */
    public List<XElement> ancestorsAndSelf() {
        List<XElement> result = new ArrayList<>();
        result.add(this);
        result.addAll(ancestors());
        return result;
    }

    /** The prefix declared for the namespace on this element or an ancestor, or null ({@code GetPrefixOfNamespace}). */
    public String getPrefixOfNamespace(XNamespace ns) {
        return prefixOf(ns.uri(), false);
    }

    /** The namespace of the prefix declared on this element or an ancestor, or null. */
    public XNamespace getNamespaceOfPrefix(String prefix) {
        if (prefix.equals("xml")) {
            return XNamespace.XML;
        }
        if (prefix.equals("xmlns")) {
            return XNamespace.XMLNS;
        }
        for (XElement element = this; element != null; element = element.parent()) {
            for (XAttribute attribute : element.attributes) {
                if (attribute.isNamespaceDeclaration() && declaredPrefix(attribute).equals(prefix)) {
                    return XNamespace.get(attribute.value());
                }
            }
        }
        return null;
    }

    void addAttribute(XAttribute attribute) {
        if (attribute(attribute.name()) != null) {
            throw new IllegalStateException("Duplicate attribute: " + attribute.name());
        }
        if (attribute.parent != null) {
            attribute = new XAttribute(attribute.name(), attribute.value());
        }
        attribute.parent = this;
        attributes.add(attribute);
    }

    void markNonEmpty() {
        emptyContent = false;
    }

    @Override
    XNode cloneNode() {
        return new XElement(this);
    }

    /**
     * Writes the element like .NET {@code ElementWriter}: prefixes come from the namespace declarations
     * of the written elements and of the ancestors; the writer declares missing ones.
     */
    @Override
    public void writeTo(XmlWriter writer) {
        Deque<List<String[]>> scopes = new ArrayDeque<>();
        List<String[]> ancestorScope = new ArrayList<>();
        List<XElement> ancestors = ancestors();
        for (int i = ancestors.size() - 1; i >= 0; i--) {
            for (XAttribute attribute : ancestors.get(i).attributes) {
                if (attribute.isNamespaceDeclaration()) {
                    ancestorScope.add(new String[] {declaredPrefix(attribute), attribute.value()});
                }
            }
        }
        scopes.push(ancestorScope);
        write(writer, this, scopes);
    }

    private static void write(XmlWriter writer, XElement element, Deque<List<String[]>> scopes) {
        List<String[]> scope = new ArrayList<>();
        for (XAttribute attribute : element.attributes) {
            if (attribute.isNamespaceDeclaration()) {
                scope.add(new String[] {declaredPrefix(attribute), attribute.value()});
            }
        }
        scopes.push(scope);
        String ns = element.name.namespaceName();
        writer.writeStartElement(resolve(scopes, ns, true), element.name.localName(), ns);
        for (XAttribute attribute : element.attributes) {
            XName attributeName = attribute.name();
            if (attribute.isNamespaceDeclaration()) {
                String prefix = declaredPrefix(attribute);
                if (prefix.isEmpty()) {
                    writer.writeAttributeString(null, "xmlns", XNamespace.XMLNS.uri(), attribute.value());
                } else {
                    writer.writeAttributeString("xmlns", prefix, XNamespace.XMLNS.uri(), attribute.value());
                }
            } else {
                String attributeNs = attributeName.namespaceName();
                String prefix = attributeNs.isEmpty() ? null : resolve(scopes, attributeNs, false);
                writer.writeAttributeString(prefix, attributeName.localName(), attributeNs, attribute.value());
            }
        }
        for (XNode node : element.nodes) {
            if (node instanceof XElement child) {
                write(writer, child, scopes);
            } else {
                node.writeTo(writer);
            }
        }
        if (element.isEmpty()) {
            writer.writeEndElement();
        } else {
            writer.writeFullEndElement();
        }
        scopes.pop();
    }

    private static String resolve(Deque<List<String[]>> scopes, String ns, boolean allowDefault) {
        if (ns.equals(XNamespace.XML.uri())) {
            return "xml";
        }
        // The innermost declaration of a prefix wins; a shadowed prefix does not count.
        List<String> seen = new ArrayList<>();
        for (List<String[]> scope : scopes) {
            for (int i = scope.size() - 1; i >= 0; i--) {
                String prefix = scope.get(i)[0];
                if (seen.contains(prefix)) {
                    continue;
                }
                seen.add(prefix);
                if (scope.get(i)[1].equals(ns) && (allowDefault || !prefix.isEmpty())) {
                    return prefix;
                }
            }
        }
        return null;
    }

    private String prefixOf(String ns, boolean allowDefault) {
        if (ns.equals(XNamespace.XML.uri())) {
            return "xml";
        }
        List<String> seen = new ArrayList<>();
        for (XElement element = this; element != null; element = element.parent()) {
            for (XAttribute attribute : element.attributes) {
                if (!attribute.isNamespaceDeclaration()) {
                    continue;
                }
                String prefix = declaredPrefix(attribute);
                if (seen.contains(prefix)) {
                    continue;
                }
                seen.add(prefix);
                if (attribute.value().equals(ns) && (allowDefault || !prefix.isEmpty())) {
                    return prefix;
                }
            }
        }
        return null;
    }

    static String declaredPrefix(XAttribute attribute) {
        return attribute.name().namespace() == XNamespace.XMLNS ? attribute.name().localName() : "";
    }

    private static void appendText(XContainer container, StringBuilder builder) {
        for (XNode node : container.nodes) {
            if (node instanceof XText text) {
                builder.append(text.value);
            } else if (node instanceof XContainer child) {
                appendText(child, builder);
            }
        }
    }
}
