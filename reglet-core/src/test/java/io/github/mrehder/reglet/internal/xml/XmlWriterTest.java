package io.github.mrehder.reglet.internal.xml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.StringWriter;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Expected strings are the output of .NET 10 XmlWriter (UTF-8, Indent = false) on macOS. */
class XmlWriterTest {
    private static String run(Consumer<XmlWriter> body, boolean omit) {
        StringWriter target = new StringWriter();
        try (XmlWriter writer = new XmlWriter(target, omit)) {
            body.accept(writer);
        }
        return target.toString();
    }

    @Test
    void declarationAndNamespaces() {
        String w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
        String r = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
        assertEquals("<?xml version=\"1.0\" encoding=\"utf-8\" standalone=\"yes\"?><w:document xmlns:r=\"" + r
            + "\" xmlns:w=\"" + w + "\"><w:body><w:p w:val=\"x\" r:id=\"rId1\" /></w:body></w:document>", run(x -> {
                x.writeStartDocument(true);
                x.writeStartElement("w", "document", w);
                x.writeAttributeString("xmlns", "r", null, r);
                x.writeStartElement("w", "body", w);
                x.writeStartElement("w", "p", w);
                x.writeAttributeString("w", "val", w, "x");
                x.writeAttributeString("r", "id", r, "rId1");
                x.writeEndElement();
                x.writeEndElement();
                x.writeEndElement();
                x.writeEndDocument();
            }, false));
    }

    @Test
    void escaping() {
        assertEquals("<?xml version=\"1.0\" encoding=\"utf-8\"?><a t=\"a&amp;b&lt;c&gt;d&quot;e'f&#x9;g&#xA;h&#xD;i\">"
            + "x&amp;y&lt;z&gt;w\"q'\tn\nr\ncrlf]]&gt;<e /><f /><g></g></a>", run(x -> {
                x.writeStartDocument();
                x.writeStartElement("a");
                x.writeAttributeString("t", "a&b<c>d\"e'f\tg\nh\ri");
                x.writeString("x&y<z>w\"q'\tn\nr\r\ncrlf]]>");
                x.writeElementString("e", "");
                x.writeStartElement("f");
                x.writeEndElement();
                x.writeStartElement("g");
                x.writeFullEndElement();
                x.writeEndElement();
            }, false));
        assertEquals("<?xml version=\"1.0\" encoding=\"utf-8\"?><a>1\n2\n3\n4 </a>", run(x -> {
            x.writeStartElement("a");
            x.writeString("1\r2\n3\r\n4 ");
            x.writeEndElement();
        }, false));
        assertThrows(IllegalArgumentException.class, () -> run(x -> {
            x.writeStartElement("a");
            x.writeString("\u0001");
        }, false));
    }

    @Test
    void generatedDeclarationsComeLastNewestFirst() {
        assertEquals("<x:a xmlns:x=\"urn:x\"><b p2:c=\"1\" x:d=\"2\" xmlns:p2=\"urn:z\" xmlns=\"urn:y\" /></x:a>", run(x -> {
            x.writeStartElement("x", "a", "urn:x");
            x.writeStartElement("b", "urn:y");
            x.writeAttributeString("c", "urn:z", "1");
            x.writeAttributeString("d", "urn:x", "2");
            x.writeEndElement();
            x.writeEndElement();
        }, true));
        assertEquals("<a p1:b=\"x\" p2:c=\"y\" xmlns:p2=\"urn:2\" xmlns:p1=\"urn:1\"><d p4:e=\"z\" p1:f=\"z\" xmlns:p4=\"urn:3\" /></a>", run(x -> {
            x.writeStartElement("a");
            x.writeAttributeString("b", "urn:1", "x");
            x.writeAttributeString("c", "urn:2", "y");
            x.writeStartElement("d");
            x.writeAttributeString("e", "urn:3", "z");
            x.writeAttributeString("f", "urn:1", "z");
            x.writeEndElement();
            x.writeEndElement();
        }, true));
        assertEquals("<w:a xmlns:w=\"urn:w\"><w:b xml:space=\"preserve\">t</w:b><raw/></w:a>", run(x -> {
            x.writeStartElement("w", "a", "urn:w");
            x.writeAttributeString("xmlns", "w", null, "urn:w");
            x.writeStartElement("w", "b", "urn:w");
            x.writeAttributeString("xml", "space", null, "preserve");
            x.writeString("t");
            x.writeEndElement();
            x.writeRaw("<raw/>");
            x.writeEndElement();
        }, true));
        assertEquals("<a xmlns=\"urn:d\"><b>ä€😀</b></a>", run(x -> {
            x.writeStartElement("a", "urn:d");
            x.writeStartElement("b", "urn:d");
            x.writeString("ä€😀");
            x.writeEndElement();
            x.writeEndElement();
        }, true));
    }
}
