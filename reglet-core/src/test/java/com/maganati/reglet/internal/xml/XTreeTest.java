package com.maganati.reglet.internal.xml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Expected strings are .NET 10 LINQ to XML output (ToString(SaveOptions.DisableFormatting)). */
class XTreeTest {
    private static final String SOURCE = "<a>\n  <b> </b>\n  <c xml:space=\"preserve\"> <d/> </c> x <e>  y  </e>"
        + "<![CDATA[ z ]]><!-- k --><?pi data?></a>";

    @Test
    void loadPreservesWhitespaceLikeXmlReader() {
        XDocument document = XmlParser.parse(SOURCE.getBytes(StandardCharsets.UTF_8), true, true);
        assertEquals("<a>\n  <b> </b>\n  <c xml:space=\"preserve\"> <d /> </c> x <e>  y  </e><![CDATA[ z ]]><!-- k --><?pi data?></a>",
            document.root().toString());
    }

    @Test
    void loadKeepsWhitespaceAroundTheRoot() {
        // XDocument.Load(XmlReader) keeps it as text nodes of the document and Save writes it again (measured with .NET 10).
        java.io.ByteArrayOutputStream saved = new java.io.ByteArrayOutputStream();
        XmlParser.parse("<?xml version=\"1.0\"?>\n<!-- c -->\n<a/>\n\n".getBytes(StandardCharsets.UTF_8), true, true).save(saved);
        assertEquals("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!-- c -->\n<a />\n\n", saved.toString(StandardCharsets.UTF_8));
        assertEquals("<a />", XDocument.parse("\n <a/>\n").toString());
    }

    @Test
    void parseDropsInsignificantWhitespace() {
        XElement element = XElement.parse(SOURCE);
        assertEquals("<a><b></b><c xml:space=\"preserve\"> <d /> </c> x <e>  y  </e><![CDATA[ z ]]><!-- k --><?pi data?></a>",
            element.toString());
        assertEquals("   x   y   z ", element.value());
    }

    @Test
    void namespacesAndEscaping() {
        XElement element = XElement.parse("<w:p xmlns:w=\"urn:w\" xmlns:r=\"urn:r\" w:a=\"1\"><w:r r:id=\"x\">t &amp; &lt; &gt; \" '</w:r>"
            + "<e/><q a=\"&#10;&quot;\"/></w:p>");
        assertEquals("<w:p xmlns:w=\"urn:w\" xmlns:r=\"urn:r\" w:a=\"1\"><w:r r:id=\"x\">t &amp; &lt; &gt; \" '</w:r><e /><q a=\"&#xA;&quot;\" /></w:p>",
            element.toString());
        XElement run = element.element(XName.of("urn:w", "r"));
        assertEquals("x", run.attributeValue(XName.of("urn:r", "id")));
        assertEquals("<w:r r:id=\"x\" xmlns:r=\"urn:r\" xmlns:w=\"urn:w\">t &amp; &lt; &gt; \" '</w:r>", run.toString());
    }

    @Test
    void builtTreeAndTextMerging() {
        XNamespace ns = XNamespace.get("urn:n");
        XElement element = new XElement(ns.name("a"), new XElement(ns.name("b"), new XAttribute(XName.of("c"), "1")), new XElement(XName.of("d")));
        assertEquals("<a xmlns=\"urn:n\"><b c=\"1\" /><d xmlns=\"\" /></a>", element.toString());
        XElement merged = new XElement(XName.of("r"), "a", "b", new XElement(XName.of("s")), "c");
        assertEquals(3, merged.nodes().size());
        assertEquals("<r>ab<s />c</r>", merged.toString());
    }

    @Test
    void rejectsDtdAndDepth() {
        assertThrows(XmlException.class, () -> XDocument.parse("<!DOCTYPE a [<!ENTITY x \"y\">]><a>&x;</a>"));
        assertThrows(XmlException.class, () -> XElement.parse("<a><b></a>"));
        String deep = "<a>".repeat(1100) + "</a>".repeat(1100);
        assertThrows(XmlException.class, () -> XmlParser.parse(deep, false, true));
        assertEquals(1100, XmlParser.parse(deep, false, false).root().descendantsAndSelf().size());
    }
}
