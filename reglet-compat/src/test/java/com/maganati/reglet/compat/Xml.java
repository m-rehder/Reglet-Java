package com.maganati.reglet.compat;

import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import java.util.List;

/** Small XML queries the checks use (LINQ to XML in C#). */
final class Xml {
    private Xml() {}

    static XElement parse(String text) {
        return XDocument.parse(text).root();
    }

    static XElement parsePreserving(String text) {
        return XDocument.parse(text, true).root();
    }

    static List<XElement> named(XElement root, String localName) {
        return root.descendantsAndSelf().stream().filter(element -> element.name().localName().equals(localName)).toList();
    }

    static String attribute(XElement element, String localName) {
        return element.attributes().stream().filter(attribute -> attribute.name().localName().equals(localName)).map(attribute -> attribute.value()).findFirst().orElse(null);
    }

    static int count(String text, String value) {
        int count = 0;
        for (int index = text.indexOf(value); index >= 0; index = text.indexOf(value, index + value.length())) {
            count++;
        }
        return count;
    }
}
