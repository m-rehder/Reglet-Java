package com.maganati.reglet.validation;

import com.maganati.reglet.internal.IssueList;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Applies Office's markup compatibility (ECMA-376 part 3) before schema validation, as Office 2019 reads a part:
 * {@code mc:AlternateContent} becomes its first choice whose namespaces are understood, else its fallback; elements and
 * attributes of Office 2010+ extension namespaces are understood and set aside unvalidated; those of other namespaces
 * listed in {@code mc:Ignorable} are dropped. An extension namespace used without being ignorable is reported, because
 * Office 2007 and other ECMA-only readers cannot open the part.
 */
final class MarkupCompatibility {
    private static final XNamespace MC = XNamespace.get("http://schemas.openxmlformats.org/markup-compatibility/2006");

    /** Marks the copies a choice leaves behind: like .NET's cloned nodes they have no line information. */
    enum Copied {
        INSTANCE
    }

    private MarkupCompatibility() {}

    static void apply(XElement root, String part, IssueList issues) {
        Set<String> ignorable = new HashSet<>();
        for (XElement element : root.descendantsAndSelf()) {
            XAttribute attribute = element.attribute(MC.name("Ignorable"));
            if (attribute != null) {
                for (String prefix : split(attribute.value())) {
                    XNamespace ns = element.getNamespaceOfPrefix(prefix);
                    if (ns != null) {
                        ignorable.add(ns.uri());
                    }
                }
            }
        }
        List<XElement> alternates = new ArrayList<>(root.descendantsAndSelf(MC.name("AlternateContent")));
        Collections.reverse(alternates);
        for (XElement alternate : alternates) {
            XElement choice = null;
            for (XElement candidate : alternate.elements(MC.name("Choice"))) {
                String requires = candidate.attributeValue(XName.of("Requires"));
                if (split(requires != null ? requires : "").stream().allMatch(prefix -> {
                    XNamespace ns = candidate.getNamespaceOfPrefix(prefix);
                    return ns != null && understood(ns.uri());
                })) {
                    choice = candidate;
                    break;
                }
            }
            if (choice == null) {
                choice = alternate.element(MC.name("Fallback"));
            }
            if (choice == null) {
                alternate.remove();
            } else {
                // .NET clones the moved nodes, and its clones carry no line information.
                List<Object> moved = new ArrayList<>();
                for (XNode node : choice.nodes()) {
                    if (node instanceof XElement element) {
                        XElement copy = new XElement(element);
                        copy.descendantsAndSelf().forEach(item -> {
                            item.addAnnotation(Copied.INSTANCE);
                            item.attributes().forEach(attribute -> attribute.addAnnotation(Copied.INSTANCE));
                        });
                        moved.add(copy);
                    } else {
                        moved.add(node);
                    }
                }
                alternate.replaceWith(moved.toArray());
            }
        }
        Set<String> reported = new HashSet<>();
        java.util.function.BiConsumer<String, Integer> report = (ns, line) -> {
            if (!ignorable.contains(ns) && reported.add(ns)) {
                issues.warning(part, line, "Uses the Office extension namespace " + ns
                        + " without declaring it in mc:Ignorable; Office 2007 and other ECMA-only readers cannot open the part.");
            }
        };
        for (XElement element : root.descendants().stream().filter(element -> drop(element.name().namespaceName(), ignorable)).toList()) {
            if (OoxmlSchemas.isOfficeExtension(element.name().namespaceName())) {
                report.accept(element.name().namespaceName(), PackageXml.line(element));
            }
            element.remove();
        }
        for (XElement element : root.descendantsAndSelf()) {
            for (XAttribute attribute : element.attributes().stream().filter(attribute -> !attribute.isNamespaceDeclaration()
                    && (attribute.name().namespace() == MC || drop(attribute.name().namespaceName(), ignorable))).toList()) {
                if (OoxmlSchemas.isOfficeExtension(attribute.name().namespaceName())) {
                    report.accept(attribute.name().namespaceName(), PackageXml.line(element));
                }
                attribute.remove();
            }
        }
    }

    /** {@code Split(' ', RemoveEmptyEntries)}. */
    private static List<String> split(String value) {
        return java.util.Arrays.stream(value.split(" ")).filter(item -> !item.isEmpty()).toList();
    }

    private static boolean understood(String ns) {
        return OoxmlSchemas.isKnown(ns) || OoxmlSchemas.isOfficeExtension(ns);
    }

    private static boolean drop(String ns, Set<String> ignorable) {
        return !ns.isEmpty() && !OoxmlSchemas.isKnown(ns) && (OoxmlSchemas.isOfficeExtension(ns) || ignorable.contains(ns));
    }
}
