package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.DocumentValidationException;
import io.github.mrehder.reglet.internal.xml.XAttribute;
import io.github.mrehder.reglet.internal.xml.XDocument;
import io.github.mrehder.reglet.internal.xml.XElement;
import io.github.mrehder.reglet.internal.xml.XNamespace;
import io.github.mrehder.reglet.internal.xml.XNode;
import io.github.mrehder.reglet.internal.xml.XText;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A canonicalizer for the subtree of an XML signature (OF-E02), following the rules of Canonical XML 1.0
 * (RFC 3076) that a {@code SignedInfo} and the signed properties of a DOCX need: UTF-8 without a
 * declaration, no self-closing tags, attributes sorted by namespace and name, the in-scope namespace
 * declarations rendered on the apex element, comments and processing instructions dropped and the
 * defined character escapes. Internal API.
 */
public final class XmlCanonicalizer {
    private XmlCanonicalizer() {}

    /** The canonical form of the subtree of the element. */
    public static byte[] canonicalize(XElement element) {
        StringBuilder builder = new StringBuilder();
        appendElement(builder, element, new HashMap<>());
        return builder.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** The canonical form of a whole document (the root element is the apex). */
    public static byte[] canonicalize(XDocument document) {
        if (document.root() == null) {
            throw new DocumentValidationException("The XML document has no root element.");
        }
        return canonicalize(document.root());
    }

    private static void appendElement(StringBuilder builder, XElement element, Map<String, String> rendered) {
        List<String[]> namespaces = inScopeNamespaces(element);
        builder.append('<').append(qualifiedName(element));
        // Namespace declarations first, sorted by prefix; one an ancestor already rendered is not repeated.
        for (String[] declaration : namespaces) {
            String prefix = declaration[0];
            String uri = declaration[1];
            if (uri.equals(rendered.get(prefix))) {
                continue;
            }
            rendered.put(prefix, uri);
            builder.append(' ').append(prefix.isEmpty() ? "xmlns" : "xmlns:" + prefix);
            builder.append("=\"").append(escapeAttribute(uri)).append('"');
        }
        // Attributes sorted by namespace URI, then by local name (no namespace first).
        List<XAttribute> attributes = new ArrayList<>();
        for (XAttribute attribute : element.attributes()) {
            if (!attribute.isNamespaceDeclaration()) {
                attributes.add(attribute);
            }
        }
        attributes.sort(Comparator.comparing((XAttribute attribute) -> attribute.name().namespaceName())
            .thenComparing(attribute -> attribute.name().localName()));
        for (XAttribute attribute : attributes) {
            builder.append(' ').append(qualifiedName(attribute, element));
            builder.append("=\"").append(escapeAttribute(attribute.value())).append('"');
        }
        builder.append('>');
        for (XNode node : element.nodes()) {
            if (node instanceof XElement child) {
                appendElement(builder, child, new HashMap<>(rendered));
            } else if (node instanceof XText text) {
                builder.append(escapeText(text.value()));
            }
        }
        builder.append("</").append(qualifiedName(element)).append('>');
    }

    /** The namespace declarations in scope at the element, sorted by prefix; the {@code xml} prefix is never rendered. */
    private static List<String[]> inScopeNamespaces(XElement element) {
        Map<String, String> declarations = new LinkedHashMap<>();
        // Outermost first, so an inner declaration overrides the outer one.
        List<XElement> chain = element.ancestorsAndSelf();
        for (int i = chain.size() - 1; i >= 0; i--) {
            for (XAttribute attribute : chain.get(i).attributes()) {
                if (attribute.isNamespaceDeclaration()) {
                    declarations.put(attribute.name().localName().equals("xmlns") ? "" : attribute.name().localName(), attribute.value());
                }
            }
        }
        // The element is the apex: a namespace it uses but does not declare is declared here. The condition
        // mirrors the C# original's precedence ((A && B) || C).
        boolean undeclaredDefault = element.name().namespace() != XNamespace.NONE && !declarations.containsKey("");
        if (undeclaredDefault || !Objects.equals(element.name().namespaceName(), declarations.get(""))) {
            String prefix = element.getPrefixOfNamespace(element.name().namespace());
            declarations.put(prefix == null || prefix.isEmpty() ? "" : prefix, element.name().namespaceName());
        }
        List<String[]> result = new ArrayList<>();
        for (Map.Entry<String, String> entry : declarations.entrySet()) {
            if (!entry.getKey().equals("xml") || !entry.getValue().equals(XNamespace.XML.uri())) {
                result.add(new String[] {entry.getKey(), entry.getValue()});
            }
        }
        result.sort(Comparator.comparing(entry -> entry[0]));
        return result;
    }

    private static String qualifiedName(XElement element) {
        String prefix = element.getPrefixOfNamespace(element.name().namespace());
        return prefix == null || prefix.isEmpty() ? element.name().localName() : prefix + ":" + element.name().localName();
    }

    private static String qualifiedName(XAttribute attribute, XElement parent) {
        if (attribute.name().namespace() == XNamespace.NONE) {
            return attribute.name().localName();
        }
        String prefix = parent.getPrefixOfNamespace(attribute.name().namespace());
        return prefix == null || prefix.isEmpty() ? attribute.name().localName() : prefix + ":" + attribute.name().localName();
    }

    private static String escapeAttribute(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
            .replace("\t", "&#x9;").replace("\n", "&#xA;").replace("\r", "&#xD;");
    }

    private static String escapeText(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\r", "&#xD;");
    }
}
