package com.maganati.reglet.validation;

import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A RELAX NG schema in XML syntax, simplified into {@link RngPattern}s: grammar, start, define and ref (non-element
 * definitions are expanded where they are referenced, elements are shared so definitions can recurse through them),
 * element, attribute, group, interleave, choice, optional, zeroOrMore, oneOrMore, mixed, list, empty, text, notAllowed,
 * value, data with param and except, and the name classes name, anyName, nsName and choice, with {@code ns} and
 * {@code datatypeLibrary} inherited. shortcut: include, externalRef, parentRef, nested grammars and combine are not
 * supported (the ODF schemas use none of them); loading fails with {@link UnsupportedOperationException} for them.
 */
final class RngSchema {
    private static final XNamespace RNG = XNamespace.get("http://relaxng.org/ns/structure/1.0");

    private final Map<String, XElement> defines = new HashMap<>();
    private final Map<XElement, RngPattern.Element> elements = new IdentityHashMap<>();
    // The element definitions in the order they were met; their contents are filled in this order.
    private final List<XElement> elementOrder = new ArrayList<>();
    private final Set<String> expanding = new HashSet<>();
    private final RngPatterns patterns = new RngPatterns();
    private final RngPattern start;
    private final Set<String> namespaces = new HashSet<>();
    private final Map<String, String> prefixes = new HashMap<>();

    RngSchema(XElement grammar) {
        if (!grammar.name().equals(RNG.name("grammar"))) {
            throw new UnsupportedOperationException("The schema root is not rng:grammar.");
        }
        for (XElement define : grammar.elements(RNG.name("define"))) {
            if (define.attribute(XName.of("combine")) != null) {
                throw new UnsupportedOperationException("rng:define with combine is not supported.");
            }
            defines.put(define.attributeValue(XName.of("name")), define);
        }
        for (XAttribute attribute : grammar.attributes()) {
            if (attribute.isNamespaceDeclaration() && attribute.name().namespace() == XNamespace.XMLNS) {
                prefixes.putIfAbsent(attribute.value(), attribute.name().localName());
            }
        }
        XElement startElement = grammar.element(RNG.name("start"));
        if (startElement == null) {
            throw new UnsupportedOperationException("The grammar has no rng:start.");
        }
        start = group(startElement.elements());

        // Fill element contents breadth-first: an element's content may reach further elements.
        for (int index = 0; index < elementOrder.size(); index++) {
            XElement next = elementOrder.get(index);
            List<XElement> children = next.elements();
            elements.get(next).content = group(next.attribute(XName.of("name")) == null ? skipFirst(children) : children);
        }
        for (XElement element : elementOrder) {
            elements.get(element).name.names().forEach(name -> namespaces.add(name.namespace()));
        }
        for (XElement attribute : grammar.descendants(RNG.name("attribute"))) {
            String name = attribute.attributeValue(XName.of("name"));
            if (name != null && name.contains(":")) {
                namespaces.add(resolveName(grammar, name, true).namespace());
            }
        }
    }

    RngPatterns patterns() {
        return patterns;
    }

    RngPattern start() {
        return start;
    }

    /** The namespaces the schema names elements or attributes in; markup in other namespaces is foreign. */
    Set<String> namespaces() {
        return namespaces;
    }

    String describe(QualifiedName name) {
        if (name.namespace().isEmpty()) {
            return name.local();
        }
        String prefix = prefixes.get(name.namespace());
        return prefix != null ? prefix + ":" + name.local() : "{" + name.namespace() + "}" + name.local();
    }

    private RngPattern group(List<XElement> children) {
        RngPattern result = patterns.empty;
        for (XElement child : children) {
            result = patterns.group(result, convert(child));
        }
        return result;
    }

    private RngPattern choice(List<XElement> children) {
        RngPattern result = null;
        for (XElement child : children) {
            RngPattern pattern = convert(child);
            result = result == null ? pattern : patterns.choice(result, pattern);
        }
        return result != null ? result : patterns.notAllowed;
    }

    private RngPattern interleave(List<XElement> children) {
        RngPattern result = patterns.empty;
        for (XElement child : children) {
            result = patterns.interleave(result, convert(child));
        }
        return result;
    }

    private RngPattern convert(XElement node) {
        if (node.name().namespace() != RNG) {
            // Annotations in other namespaces carry no meaning.
            return patterns.empty;
        }
        switch (node.name().localName()) {
            case "element": {
                RngPattern.Element element = elements.get(node);
                if (element == null) {
                    element = patterns.element(nameClassOf(node, false));
                    elements.put(node, element);
                    elementOrder.add(node);
                }
                return element;
            }
            case "attribute": {
                List<XElement> children = node.elements();
                List<XElement> content = node.attribute(XName.of("name")) == null ? skipFirst(children) : children;
                return patterns.attribute(nameClassOf(node, true), content.isEmpty() ? patterns.text : group(content));
            }
            case "group":
                return group(node.elements());
            case "interleave":
                return interleave(node.elements());
            case "choice":
                return choice(node.elements());
            case "optional":
                return patterns.choice(group(node.elements()), patterns.empty);
            case "zeroOrMore":
                return patterns.choice(patterns.oneOrMore(group(node.elements())), patterns.empty);
            case "oneOrMore":
                return patterns.oneOrMore(group(node.elements()));
            case "mixed":
                return patterns.interleave(group(node.elements()), patterns.text);
            case "list":
                return patterns.list(group(node.elements()));
            case "empty":
                return patterns.empty;
            case "text":
                return patterns.text;
            case "notAllowed":
                return patterns.notAllowed;
            case "ref": {
                String name = node.attributeValue(XName.of("name"));
                XElement define = defines.get(name);
                if (define == null) {
                    throw new UnsupportedOperationException("rng:ref to the undefined '" + name + "'.");
                }
                if (!expanding.add(name)) {
                    throw new UnsupportedOperationException("The definition '" + name + "' refers to itself outside an element.");
                }
                try {
                    return group(define.elements());
                } finally {
                    expanding.remove(name);
                }
            }
            case "value":
                return patterns.value(datatypeOf(node, true), node.value());
            case "data": {
                XElement except = node.element(RNG.name("except"));
                return patterns.data(datatypeOf(node, false), except == null ? null : choice(except.elements()));
            }
            default:
                throw new UnsupportedOperationException("rng:" + node.name().localName() + " is not supported.");
        }
    }

    private Datatype datatypeOf(XElement node, boolean defaultToken) {
        String type = node.attributeValue(XName.of("type"));
        if (defaultToken && type == null) {
            return Datatype.create("", "token", List.of());
        }
        String library = "";
        for (XElement ancestor : node.ancestorsAndSelf()) {
            String value = ancestor.attributeValue(XName.of("datatypeLibrary"));
            if (value != null) {
                library = value;
                break;
            }
        }
        List<String[]> parameters = node.elements(RNG.name("param")).stream()
                .map(parameter -> new String[] {parameter.attributeValue(XName.of("name")), parameter.value()}).toList();
        return Datatype.create(library, type != null ? type : "token", parameters);
    }

    private NameClass nameClassOf(XElement node, boolean isAttribute) {
        String name = node.attributeValue(XName.of("name"));
        if (name != null) {
            return new NameClass.Single(resolveName(node, name, isAttribute));
        }
        return nameClassFrom(node.elements().get(0), isAttribute);
    }

    private NameClass nameClassFrom(XElement node, boolean isAttribute) {
        XElement exceptNode = node.element(RNG.name("except"));
        NameClass except = exceptNode != null ? choices(exceptNode.elements(), isAttribute) : null;
        return switch (node.name().localName()) {
            case "name" -> new NameClass.Single(resolveName(node, NetText.trim(node.value()), isAttribute));
            case "anyName" -> new NameClass.Any(except);
            case "nsName" -> new NameClass.Namespace(inheritedNs(node), except);
            case "choice" -> choices(node.elements(), isAttribute);
            default -> throw new UnsupportedOperationException("The name class rng:" + node.name().localName() + " is not supported.");
        };
    }

    private NameClass choices(List<XElement> nodes, boolean isAttribute) {
        NameClass result = null;
        for (XElement node : nodes) {
            NameClass next = nameClassFrom(node, isAttribute);
            result = result == null ? next : new NameClass.Choice(result, next);
        }
        if (result == null) {
            throw new UnsupportedOperationException("An empty name class choice is not supported.");
        }
        return result;
    }

    /** A prefixed name takes its prefix's namespace; an unprefixed one the inherited ns (attributes: none, unless the node says). */
    private static QualifiedName resolveName(XElement node, String name, boolean isAttribute) {
        int colon = name.indexOf(':');
        if (colon > 0) {
            XNamespace ns = node.getNamespaceOfPrefix(name.substring(0, colon));
            if (ns == null) {
                throw new UnsupportedOperationException("The prefix of '" + name + "' is not declared.");
            }
            return new QualifiedName(ns.uri(), name.substring(colon + 1));
        }
        String attributeNs = node.attributeValue(XName.of("ns"));
        return new QualifiedName(isAttribute ? (attributeNs != null ? attributeNs : "") : inheritedNs(node), name);
    }

    private static List<XElement> skipFirst(List<XElement> items) {
        return items.isEmpty() ? items : items.subList(1, items.size());
    }

    private static String inheritedNs(XElement node) {
        for (XElement ancestor : node.ancestorsAndSelf()) {
            String value = ancestor.attributeValue(XName.of("ns"));
            if (value != null) {
                return value;
            }
        }
        return "";
    }
}
