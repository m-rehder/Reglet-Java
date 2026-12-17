package com.maganati.reglet.internal.xml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    /** The depth counts like XmlReader.Depth: the root is 0 and a text, comment, CDATA or PI child one below its element (measured with .NET 10). */
    @Test
    void limitsDepthLikeXmlReader() {
        java.util.function.BiFunction<Integer, String, String> nest = (count, inner) -> "<a>".repeat(count) + inner + "</a>".repeat(count);
        for (String allowed : new String[] {nest.apply(1025, ""), nest.apply(1024, "x"), nest.apply(1024, "<b/>")}) {
            XmlParser.parse(allowed, true, true);
        }
        for (String rejected : new String[] {nest.apply(1026, ""), nest.apply(1025, "x"), nest.apply(1025, " "), nest.apply(1025, "<!--c-->"),
                nest.apply(1025, "<![CDATA[c]]>"), nest.apply(1025, "<?p x?>"), nest.apply(1025, "<b/>")}) {
            XmlException exception = assertThrows(XmlException.class, () -> XmlParser.parse(rejected, true, true));
            assertEquals(true, exception.getMessage().startsWith("The XML is nested deeper than 1024 levels."), exception.getMessage());
        }
    }

    /** The parser keeps its own stack: 1024 levels failed with a StackOverflowError on Linux with Java 21 (1 MB thread stack). */
    @Test
    void parsesDeepXmlOnASmallStack() throws InterruptedException {
        String allowed = "<a>".repeat(1025) + "</a>".repeat(1025);
        String unlimited = "<a>".repeat(100_000) + "</a>".repeat(100_000);
        Throwable[] failure = new Throwable[1];
        Thread thread = new Thread(null, () -> {
            try {
                XmlParser.parse(allowed, true, true);
                XmlParser.parse(unlimited, false, false);
            } catch (Throwable throwable) {
                failure[0] = throwable;
            }
        }, "small-stack", 128 * 1024);
        thread.start();
        thread.join();
        assertEquals(null, failure[0]);
    }

    /** Audit 2026-11-28: names from parsed documents are interned weakly, so foreign names do not keep memory forever. */
    @Test
    void refusesNamesWithAnEmptyPart() {
        for (String xml : new String[] { "<a:r xmlns:a='u'><a: v='1'/></a:r>", "<a:r xmlns:a='u' a:='1'/>", "<:r/>", "<a:b:c xmlns:a='u'/>" }) {
            assertThrows(XmlException.class, () -> XmlParser.parse(xml, true, true), xml);
        }
    }

    @Test
    void namesNobodyUsesAreFreed() throws InterruptedException {
        XNamespace namespace = XNamespace.get("urn:reglet:test:weak");
        StringBuilder xml = new StringBuilder("<r xmlns='urn:reglet:test:weak'>");
        for (int i = 0; i < 20_000; i++) {
            xml.append("<n").append(i).append("/>");
        }
        XDocument document = XmlParser.parse(xml.append("</r>").toString().getBytes(StandardCharsets.UTF_8), true, true);
        assertSame(document.root().elements().get(5).name(), XName.of("urn:reglet:test:weak", "n5"), "interned while in use");
        assertTrue(namespace.names.size() > 20_000);
        document = null;
        for (int round = 0; round < 50 && namespace.names.size() > 100; round++) {
            System.gc();
            Thread.sleep(20);
        }
        assertTrue(namespace.names.size() <= 100, "left: " + namespace.names.size());
    }
}
