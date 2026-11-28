package com.maganati.reglet.validation;

import com.maganati.reglet.internal.IssueList;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.transform.Source;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.ValidatorHandler;
import org.w3c.dom.ls.LSInput;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.AttributesImpl;
import org.xml.sax.helpers.LocatorImpl;

/**
 * The ECMA-376 5th edition Transitional schemas (part 4) and the OPC content-types and relationships schemas (part 2),
 * embedded unmodified and compiled once by the JDK's schema validator. Imports resolve to the embedded files only;
 * nothing is fetched. The findings carry the JDK's (Xerces) wording, not .NET's.
 */
final class OoxmlSchemas {
    private static final String BASE = "file:///reglet/schemas/";
    // In ordinal order, as the C# original adds them; xml.xsd stands in for .NET's built-in XML namespace schema.
    private static final String[] FILES = {
        "xml.xsd", "dml-chart.xsd", "dml-chartDrawing.xsd", "dml-diagram.xsd", "dml-lockedCanvas.xsd", "dml-main.xsd", "dml-picture.xsd",
        "dml-spreadsheetDrawing.xsd", "dml-wordprocessingDrawing.xsd", "opc-contentTypes.xsd", "opc-relationships.xsd", "pml.xsd",
        "shared-additionalCharacteristics.xsd", "shared-bibliography.xsd", "shared-commonSimpleTypes.xsd", "shared-customXmlDataProperties.xsd",
        "shared-customXmlSchemaProperties.xsd", "shared-documentPropertiesCustom.xsd", "shared-documentPropertiesExtended.xsd",
        "shared-documentPropertiesVariantTypes.xsd", "shared-math.xsd", "shared-relationshipReference.xsd", "sml.xsd", "vml-main.xsd",
        "vml-officeDrawing.xsd", "vml-presentationDrawing.xsd", "vml-spreadsheetDrawing.xsd", "vml-wordprocessingDrawing.xsd", "wml.xsd",
    };

    private OoxmlSchemas() {}

    private static final class Compiled {
        static final Schema SCHEMA;
        static final Set<String> NAMESPACES = new HashSet<>();

        static {
            try {
                SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
                factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
                factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
                factory.setResourceResolver((type, namespace, publicId, systemId, baseUri) -> {
                    String file = systemId != null ? systemId.substring(systemId.lastIndexOf('/') + 1) : null;
                    if (file == null || !List.of(FILES).contains(file)) {
                        throw new IllegalStateException("The schema '" + systemId + "' is not bundled with the validator.");
                    }
                    return new Input(BASE + file, open(file));
                });
                List<Source> sources = new ArrayList<>();
                for (String file : FILES) {
                    sources.add(new StreamSource(open(file), BASE + file));
                    if (!file.equals("xml.xsd")) {
                        try (InputStream stream = open(file)) {
                            XElement root = ReaderGuard.loadXml(stream).root();
                            String target = root.attributeValue(XName.of("targetNamespace"));
                            NAMESPACES.add(target != null ? target : "");
                        }
                    }
                }
                SCHEMA = factory.newSchema(sources.toArray(Source[]::new));
            } catch (SAXException | IOException exception) {
                throw new IllegalStateException("The embedded ECMA-376 schemas do not compile.", exception);
            }
        }
    }

    private static InputStream open(String file) {
        InputStream stream = OoxmlSchemas.class.getResourceAsStream("schemas/" + file);
        if (stream == null) {
            throw new IllegalStateException("The schema " + file + " is not embedded.");
        }
        return stream;
    }

    /** Whether a namespace has a schema here. */
    static boolean isKnown(String ns) {
        return Compiled.NAMESPACES.contains(ns);
    }

    /** Microsoft's Office 2010+ extension namespaces, which Office 2019 understands; their content is not schema-checked. */
    static boolean isOfficeExtension(String ns) {
        return ns.startsWith("http://schemas.microsoft.com/office/");
    }

    /**
     * Validates the document tree as it stands (after markup compatibility). The tree is fed to the validator as SAX
     * events; a finding takes the line of the element being validated. Two habits of .NET's validator are kept: an
     * element that is not allowed where it stands is one finding, its own attributes and content are not checked; and a
     * value that does not fit its type is one finding (Xerces reports the facet and then the attribute or element).
     * shortcut: a finding about an attribute takes its element's line (.NET: the attribute's); they differ only when the
     * attributes span lines.
     */
    static void validate(XDocument document, String part, IssueList issues) {
        Feed feed = new Feed(Compiled.SCHEMA.newValidatorHandler(), part, issues);
        try {
            feed.handler.setProperty("http://apache.org/xml/properties/locale", Locale.ROOT);
            feed.handler.setErrorHandler(feed);
            feed.handler.setDocumentLocator(feed.locator);
            feed.handler.startDocument();
            if (document.root() != null) {
                feed.element(document.root());
            }
            feed.handler.endDocument();
            feed.flush();
        } catch (SAXException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    /** Feeds one document to the validator and turns its errors into findings. */
    private static final class Feed implements ErrorHandler {
        private static final Pattern DETAIL = Pattern.compile("^cvc-(datatype-valid|enumeration-valid|pattern-valid|length-valid|minLength-valid|maxLength-valid"
                + "|minInclusive-valid|maxInclusive-valid|minExclusive-valid|maxExclusive-valid|totalDigits-valid|fractionDigits-valid|id\\.2)[.0-9]*: ");
        private static final Pattern SUMMARY = Pattern.compile("^cvc-(attribute\\.3|type\\.3\\.1\\.3|elt\\.5\\.2\\.2\\.2\\.[12]): ");
        private static final Pattern MISPLACED = Pattern.compile("^cvc-complex-type\\.2\\.4\\.[ad]: ");

        final ValidatorHandler handler;
        final LocatorImpl locator = new LocatorImpl();
        private final String part;
        private final IssueList issues;
        private int depth;
        private int skipFrom = Integer.MAX_VALUE;
        private boolean starting;
        private String pending;
        private Integer pendingLine;

        Feed(ValidatorHandler handler, String part, IssueList issues) {
            this.handler = handler;
            this.part = part;
            this.issues = issues;
        }

        @Override
        public void warning(SAXParseException exception) {
            // .NET reports only errors.
        }

        @Override
        public void fatalError(SAXParseException exception) {
            error(exception);
        }

        @Override
        public void error(SAXParseException exception) {
            if (depth >= skipFrom) {
                return;
            }
            String message = exception.getMessage();
            Integer line = exception.getLineNumber() > 0 ? exception.getLineNumber() : null;
            if (DETAIL.matcher(message).find()) {
                flush();
                pending = message;
                pendingLine = line;
                return;
            }
            if (pending != null && SUMMARY.matcher(message).find()) {
                issues.error(part, pendingLine, message + " " + DETAIL.matcher(pending).replaceFirst(""));
                pending = null;
                return;
            }
            flush();
            issues.error(part, line, message);
            if (starting && MISPLACED.matcher(message).find()) {
                skipFrom = depth;
            }
        }

        void flush() {
            if (pending != null) {
                issues.error(part, pendingLine, pending);
                pending = null;
            }
        }

        void element(XElement element) throws SAXException {
            ReaderGuard.ensureStack();
            List<String> prefixes = new ArrayList<>();
            AttributesImpl attributes = new AttributesImpl();
            for (XAttribute attribute : element.attributes()) {
                XName name = attribute.name();
                if (attribute.isNamespaceDeclaration()) {
                    String prefix = name.namespace() == XNamespace.XMLNS ? name.localName() : "";
                    prefixes.add(prefix);
                    handler.startPrefixMapping(prefix, attribute.value());
                } else if (name.namespace() == XNamespace.XML && (name.localName().equals("lang") || name.localName().equals("space"))) {
                    // .NET's validator allows xml:lang and xml:space on every element, also where the schema has a simple
                    // type (SpreadsheetML <t xml:space="preserve">); a wrong xml:space value the parser already rejects.
                    continue;
                } else {
                    attributes.addAttribute(name.namespaceName(), name.localName(), qualified(element, name), "CDATA", attribute.value());
                }
            }
            Integer line = PackageXml.line(element);
            int lineNumber = line != null ? line : -1;
            XName name = element.name();
            String qName = qualified(element, name);
            depth++;
            locator.setLineNumber(lineNumber);
            starting = true;
            handler.startElement(name.namespaceName(), name.localName(), qName, attributes);
            starting = false;
            flush();
            for (XNode node : element.nodes()) {
                if (node instanceof XElement child) {
                    element(child);
                } else if (node instanceof XText text) {
                    locator.setLineNumber(lineNumber);
                    char[] characters = text.value().toCharArray();
                    handler.characters(characters, 0, characters.length);
                    flush();
                }
            }
            locator.setLineNumber(lineNumber);
            handler.endElement(name.namespaceName(), name.localName(), qName);
            flush();
            if (depth == skipFrom) {
                skipFrom = Integer.MAX_VALUE;
            }
            depth--;
            for (String prefix : prefixes) {
                handler.endPrefixMapping(prefix);
            }
        }
    }

    private static String qualified(XElement scope, XName name) {
        if (name.namespaceName().isEmpty()) {
            return name.localName();
        }
        String prefix = scope.getPrefixOfNamespace(name.namespace());
        return prefix != null && !prefix.isEmpty() ? prefix + ":" + name.localName() : name.localName();
    }

    /** An embedded schema for an import. */
    private record Input(String systemId, InputStream stream) implements LSInput {
        @Override public java.io.Reader getCharacterStream() { return null; }
        @Override public void setCharacterStream(java.io.Reader characterStream) { throw new UnsupportedOperationException(); }
        @Override public InputStream getByteStream() { return stream; }
        @Override public void setByteStream(InputStream byteStream) { throw new UnsupportedOperationException(); }
        @Override public String getStringData() { return null; }
        @Override public void setStringData(String stringData) { throw new UnsupportedOperationException(); }
        @Override public String getSystemId() { return systemId; }
        @Override public void setSystemId(String systemId) { throw new UnsupportedOperationException(); }
        @Override public String getPublicId() { return null; }
        @Override public void setPublicId(String publicId) { throw new UnsupportedOperationException(); }
        @Override public String getBaseURI() { return null; }
        @Override public void setBaseURI(String baseURI) { throw new UnsupportedOperationException(); }
        @Override public String getEncoding() { return null; }
        @Override public void setEncoding(String encoding) { throw new UnsupportedOperationException(); }
        @Override public boolean getCertifiedText() { return false; }
        @Override public void setCertifiedText(boolean certifiedText) { throw new UnsupportedOperationException(); }
    }
}
