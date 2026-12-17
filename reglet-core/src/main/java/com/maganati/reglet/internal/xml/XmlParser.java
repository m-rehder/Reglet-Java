package com.maganati.reglet.internal.xml;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A non-validating XML 1.0 parser for the {@link XDocument} tree. It never processes a DTD (a
 * {@code <!DOCTYPE} fails, as with .NET {@code DtdProcessing.Prohibit}), so there are no external
 * entities; it limits the element depth, keeps the attribute order including namespace declarations
 * and tells {@code <a/>} from {@code <a></a>} like .NET. Internal API.
 */
public final class XmlParser {
    private static final Pattern ENCODING = Pattern.compile("^<\\?xml[^>]*?encoding\\s*=\\s*[\"']([A-Za-z0-9._\\-]+)[\"']");

    private final String text;
    private final boolean preserveWhitespace;
    private final int maxDepth;
    private int pos;
    private int line = 1;
    private int lineStart;

    private XmlParser(String text, boolean preserveWhitespace, int maxDepth) {
        this.text = text;
        this.preserveWhitespace = preserveWhitespace;
        this.maxDepth = maxDepth;
    }

    /**
     * Parses a string.
     *
     * @param preserveWhitespace keep whitespace-only text ({@code LoadOptions.PreserveWhitespace}, and
     *     what {@code XDocument.Load(XmlReader)} does); otherwise it is dropped outside {@code xml:space="preserve"}
     * @param limitDepth fail beyond depth 1024 counted like {@code XmlReader.Depth} ({@code ReaderGuard.MaxXmlDepth})
     * @throws XmlException the XML is malformed or has a DTD
     */
    public static XDocument parse(String xml, boolean preserveWhitespace, boolean limitDepth) {
        String source = xml.startsWith("\uFEFF") ? xml.substring(1) : xml;
        return new XmlParser(source, preserveWhitespace, limitDepth ? 1024 : Integer.MAX_VALUE).document();
    }

    /** Parses bytes: BOM, then the declared encoding, then UTF-8. */
    public static XDocument parse(byte[] data, boolean preserveWhitespace, boolean limitDepth) {
        return parse(decode(data), preserveWhitespace, limitDepth);
    }

    /** Reads the stream to the end (it stays open) and parses it. */
    public static XDocument parse(InputStream input, boolean preserveWhitespace, boolean limitDepth) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try {
            input.transferTo(buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return parse(buffer.toByteArray(), preserveWhitespace, limitDepth);
    }

    private static String decode(byte[] data) {
        int n = data.length;
        if (n >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return new String(data, 3, n - 3, StandardCharsets.UTF_8);
        }
        if (n >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            return new String(data, 2, n - 2, StandardCharsets.UTF_16LE);
        }
        if (n >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            return new String(data, 2, n - 2, StandardCharsets.UTF_16BE);
        }
        if (n >= 4 && data[0] == '<' && data[1] == 0 && data[2] == '?' && data[3] == 0) {
            return new String(data, StandardCharsets.UTF_16LE);
        }
        if (n >= 4 && data[0] == 0 && data[1] == '<' && data[2] == 0 && data[3] == '?') {
            return new String(data, StandardCharsets.UTF_16BE);
        }
        String head = new String(data, 0, Math.min(n, 200), StandardCharsets.ISO_8859_1);
        Matcher matcher = ENCODING.matcher(head);
        if (matcher.find()) {
            String name = matcher.group(1);
            if (!name.equalsIgnoreCase("utf-8")) {
                try {
                    return new String(data, Charset.forName(name));
                } catch (IllegalArgumentException e) {
                    throw new XmlException("System does not support '" + name + "' encoding.", 1, 1);
                }
            }
        }
        return new String(data, StandardCharsets.UTF_8);
    }

    private XDocument document() {
        XDocument document = new XDocument();
        if (text.startsWith("<?xml") && text.length() > 5 && isSpace(text.charAt(5))) {
            document.setDeclaration(declaration());
        }
        boolean rootSeen = false;
        while (pos < text.length()) {
            if (text.startsWith("<!--", pos)) {
                document.add(comment());
            } else if (text.startsWith("<?", pos)) {
                document.add(processingInstruction());
            } else if (text.startsWith("<!DOCTYPE", pos)) {
                throw error("For security reasons DTD is prohibited in this XML document.");
            } else if (text.charAt(pos) == '<') {
                if (rootSeen) {
                    throw error("There are multiple root elements.");
                }
                rootSeen = true;
                // The root has depth 0, like XmlReader.Depth.
                document.add(element(new HashMap<>(Map.of("xml", XNamespace.XML.uri(), "", "")), false, 0));
            } else if (isSpace(text.charAt(pos))) {
                // XDocument.Load(XmlReader) keeps the white space around the root as text nodes of the document.
                int start = pos;
                while (pos < text.length() && isSpace(text.charAt(pos))) {
                    advance();
                }
                if (preserveWhitespace) {
                    document.add(new XText(text.substring(start, pos).replace("\r\n", "\n").replace('\r', '\n')));
                }
            } else {
                throw error("Data at the root level is invalid.");
            }
        }
        if (!rootSeen) {
            throw error("Root element is missing.");
        }
        return document;
    }

    private XDeclaration declaration() {
        pos = 5;
        Map<String, String> values = new HashMap<>();
        while (true) {
            skipSpace();
            if (text.startsWith("?>", pos)) {
                pos += 2;
                break;
            }
            String name = name();
            skipSpace();
            expect('=');
            skipSpace();
            values.put(name, quoted());
        }
        if (!values.containsKey("version")) {
            throw error("Version number is missing from the XML declaration.");
        }
        return new XDeclaration(values.get("version"), values.get("encoding"), values.get("standalone"));
    }

    /** An element whose start tag is read and whose content is still being parsed. */
    private static final class Open {
        final XElement element;
        final String qualifiedName;
        final Map<String, String> scope;
        final boolean preserve;
        final int depth;
        final boolean selfClosing;
        final StringBuilder pending = new StringBuilder();
        boolean pendingHasContent;

        Open(XElement element, String qualifiedName, Map<String, String> scope, boolean preserve, int depth, boolean selfClosing) {
            this.element = element;
            this.qualifiedName = qualifiedName;
            this.scope = scope;
            this.preserve = preserve;
            this.depth = depth;
            this.selfClosing = selfClosing;
        }
    }

    /** Parses an element with a stack of open elements instead of recursion, so 1024 levels fit any thread stack. */
    private XElement element(Map<String, String> outer, boolean preserveScope, int depth) {
        Open root = startTag(outer, preserveScope, depth);
        if (root.selfClosing) {
            return root.element;
        }
        Deque<Open> open = new ArrayDeque<>();
        open.push(root);
        while (true) {
            Open current = open.peek();
            XElement element = current.element;
            StringBuilder pending = current.pending;
            if (pos >= text.length()) {
                throw error("Unexpected end of file has occurred. The following elements are not closed: " + current.qualifiedName + ".");
            }
            char c = text.charAt(pos);
            if (c != '<') {
                if (c == '&') {
                    pending.append(reference());
                    current.pendingHasContent = true;
                } else {
                    int start = pos;
                    while (pos < text.length() && text.charAt(pos) != '<' && text.charAt(pos) != '&') {
                        advance();
                    }
                    String chunk = normalizeLines(text.substring(start, pos));
                    checkChars(chunk);
                    if (chunk.contains("]]>")) {
                        throw error("']]>' is not allowed in character data.");
                    }
                    pending.append(chunk);
                    current.pendingHasContent |= !isAllSpace(chunk);
                }
                continue;
            }
            if (pending.length() > 0) {
                // XmlReader also counts text, white space included, one level below its element.
                checkDepth(current.depth + 1);
            }
            flushText(element, pending, current.pendingHasContent || current.preserve || preserveWhitespace);
            pending.setLength(0);
            current.pendingHasContent = false;
            if (text.startsWith("</", pos)) {
                pos += 2;
                String end = name();
                if (!end.equals(current.qualifiedName)) {
                    throw error("The '" + current.qualifiedName + "' start tag does not match the end tag of '" + end + "'.");
                }
                skipSpace();
                expect('>');
                open.pop();
                if (open.isEmpty()) {
                    return element;
                }
            } else if (text.startsWith("<!--", pos)) {
                checkDepth(current.depth + 1);
                element.add(comment());
            } else if (text.startsWith("<![CDATA[", pos)) {
                checkDepth(current.depth + 1);
                pos += 9;
                int end = text.indexOf("]]>", pos);
                if (end < 0) {
                    throw error("Unexpected end of file while parsing CDATA.");
                }
                String data = normalizeLines(text.substring(pos, end));
                checkChars(data);
                countLines(pos, end);
                pos = end + 3;
                element.add(new XCData(data));
            } else if (text.startsWith("<?", pos)) {
                checkDepth(current.depth + 1);
                element.add(processingInstruction());
            } else if (text.startsWith("<!", pos)) {
                throw error("Unexpected markup.");
            } else {
                Open child = startTag(current.scope, current.preserve, current.depth + 1);
                element.add(child.element);
                if (!child.selfClosing) {
                    open.push(child);
                }
            }
        }
    }

    /** Reads a start tag with its attributes; the element is marked non-empty unless the tag closes itself. */
    private Open startTag(Map<String, String> outer, boolean preserveScope, int depth) {
        checkDepth(depth);
        int elementLine = line;
        int elementColumn = pos - lineStart + 2;
        expect('<');
        String qualifiedName = name();
        List<String[]> rawAttributes = new ArrayList<>();
        List<int[]> positions = new ArrayList<>();
        Map<String, String> scope = outer;
        boolean selfClosing;
        while (true) {
            boolean spaced = skipSpace();
            if (pos >= text.length()) {
                throw error("Unexpected end of file.");
            }
            char c = text.charAt(pos);
            if (c == '/') {
                pos++;
                expect('>');
                selfClosing = true;
                break;
            }
            if (c == '>') {
                pos++;
                selfClosing = false;
                break;
            }
            if (!spaced) {
                throw error("'" + c + "' is an unexpected token. Expecting white space.");
            }
            positions.add(new int[] {line, pos - lineStart + 1});
            String attributeName = name();
            skipSpace();
            expect('=');
            skipSpace();
            String value = attributeValue();
            if (attributeName.equals("xmlns") || attributeName.startsWith("xmlns:")) {
                if (scope == outer) {
                    scope = new HashMap<>(outer);
                }
                String prefix = attributeName.equals("xmlns") ? "" : attributeName.substring(6);
                if (!prefix.isEmpty() && value.isEmpty()) {
                    throw error("Invalid namespace declaration.");
                }
                scope.put(prefix, value);
            }
            rawAttributes.add(new String[] {attributeName, value});
        }
        XElement element = new XElement(resolve(qualifiedName, scope, true, elementLine, elementColumn));
        element.line = elementLine;
        element.column = elementColumn;
        boolean preserve = preserveScope;
        for (int i = 0; i < rawAttributes.size(); i++) {
            String attributeName = rawAttributes.get(i)[0];
            String value = rawAttributes.get(i)[1];
            XName name;
            if (attributeName.equals("xmlns")) {
                name = XName.of("xmlns");
            } else if (attributeName.startsWith("xmlns:")) {
                name = XNamespace.XMLNS.name(attributeName.substring(6));
            } else {
                name = resolve(attributeName, scope, false, positions.get(i)[0], positions.get(i)[1]);
            }
            if (element.attribute(name) != null) {
                throw error("'" + attributeName + "' is a duplicate attribute name.");
            }
            if (name == XNamespace.XML.name("space")) {
                if (!value.equals("preserve") && !value.equals("default")) {
                    // As XmlReader: the only values are "default" and "preserve".
                    throw new XmlException("'" + value + "' is an invalid xml:space value.", positions.get(i)[0], positions.get(i)[1]);
                }
                preserve = value.equals("preserve") || (!value.equals("default") && preserve);
            }
            XAttribute attribute = new XAttribute(name, value);
            attribute.line = positions.get(i)[0];
            attribute.column = positions.get(i)[1];
            element.addAttribute(attribute);
        }
        if (!selfClosing) {
            element.markNonEmpty();
        }
        return new Open(element, qualifiedName, scope, preserve, depth, selfClosing);
    }

    /** Fails beyond the depth limit; {@code depth} counts like XmlReader.Depth (root = 0, its text = 1). */
    private void checkDepth(int depth) {
        if (depth > maxDepth) {
            throw error("The XML is nested deeper than " + maxDepth + " levels.");
        }
    }

    private static void flushText(XElement element, StringBuilder pending, boolean keep) {
        if (pending.length() > 0 && keep) {
            // Add would merge with a preceding XText; a CDATA or element in between keeps them apart, as in .NET.
            element.add(new XText(pending.toString()));
        }
    }

    /** Resolves a prefixed name; an undeclared prefix is reported at the name, as .NET does. */
    private XName resolve(String qualifiedName, Map<String, String> scope, boolean element, int nameLine, int nameColumn) {
        int colon = qualifiedName.indexOf(':');
        if (colon < 0) {
            return element ? XNamespace.get(scope.getOrDefault("", "")).name(qualifiedName) : XName.of(qualifiedName);
        }
        String prefix = qualifiedName.substring(0, colon);
        if (prefix.isEmpty() || !isNcName(qualifiedName.substring(colon + 1))) {
            throw new XmlException("The name '" + qualifiedName + "' is not a qualified name.", nameLine, nameColumn);
        }
        String ns = scope.get(prefix);
        if (ns == null) {
            throw new XmlException("'" + prefix + "' is an undeclared prefix.", nameLine, nameColumn);
        }
        return XNamespace.get(ns).name(qualifiedName.substring(colon + 1));
    }

    private XComment comment() {
        pos += 4;
        int end = text.indexOf("--", pos);
        if (end < 0) {
            throw error("Unexpected end of file while parsing Comment.");
        }
        if (!text.startsWith("-->", end)) {
            throw error("An XML comment cannot contain '--'.");
        }
        String value = normalizeLines(text.substring(pos, end));
        checkChars(value);
        countLines(pos, end);
        pos = end + 3;
        return new XComment(value);
    }

    private XProcessingInstruction processingInstruction() {
        pos += 2;
        String target = name();
        if (target.equalsIgnoreCase("xml")) {
            throw error("Unexpected XML declaration. The XML declaration must be the first node in the document.");
        }
        skipSpace();
        int end = text.indexOf("?>", pos);
        if (end < 0) {
            throw error("Unexpected end of file while parsing processing instruction.");
        }
        String data = normalizeLines(text.substring(pos, end));
        checkChars(data);
        countLines(pos, end);
        pos = end + 2;
        return new XProcessingInstruction(target, data);
    }

    private String attributeValue() {
        char quote = pos < text.length() ? text.charAt(pos) : 0;
        if (quote != '"' && quote != '\'') {
            throw error("'" + quote + "' is an unexpected token. The expected token is '\"' or '''.");
        }
        pos++;
        StringBuilder value = new StringBuilder();
        while (true) {
            if (pos >= text.length()) {
                throw error("There is an unclosed literal string.");
            }
            char c = text.charAt(pos);
            if (c == quote) {
                pos++;
                return value.toString();
            }
            if (c == '<') {
                throw error("'<', hexadecimal value 0x3C, is an invalid attribute character.");
            }
            if (c == '&') {
                value.append(reference());
            } else if (c == '\r') {
                // Attribute value normalization: each line break and whitespace character becomes a space.
                advance();
                if (pos < text.length() && text.charAt(pos) == '\n') {
                    pos++;
                }
                value.append(' ');
            } else if (c == '\n' || c == '\t') {
                advance();
                value.append(' ');
            } else {
                checkChar(c, pos + 1 < text.length() ? text.charAt(pos + 1) : 0);
                if (Character.isHighSurrogate(c)) {
                    value.append(c);
                    pos++;
                    c = text.charAt(pos);
                }
                value.append(c);
                pos++;
            }
        }
    }

    private String reference() {
        int end = text.indexOf(';', pos);
        if (end < 0 || end - pos > 12) {
            throw error("An error occurred while parsing EntityName.");
        }
        String name = text.substring(pos + 1, end);
        pos = end + 1;
        switch (name) {
            case "lt":
                return "<";
            case "gt":
                return ">";
            case "amp":
                return "&";
            case "apos":
                return "'";
            case "quot":
                return "\"";
            default:
                break;
        }
        if (name.startsWith("#")) {
            int code;
            try {
                code = name.startsWith("#x") ? Integer.parseInt(name.substring(2), 16) : Integer.parseInt(name.substring(1));
            } catch (NumberFormatException e) {
                throw error("Invalid syntax for a character reference.");
            }
            if (!isXmlChar(code)) {
                throw error("Invalid character reference: " + name + ".");
            }
            return new String(Character.toChars(code));
        }
        throw error("Reference to undeclared entity '" + name + "'.");
    }

    private String name() {
        int start = pos;
        if (pos >= text.length() || !isNameStart(text.codePointAt(pos))) {
            throw error("Name cannot begin with the '" + (pos < text.length() ? text.charAt(pos) : ' ') + "' character.");
        }
        while (pos < text.length() && isNameChar(text.codePointAt(pos))) {
            pos += Character.charCount(text.codePointAt(pos));
        }
        if (pos >= text.length()) {
            throw error("Unexpected end of file while parsing Name has occurred.");
        }
        return text.substring(start, pos);
    }

    private String quoted() {
        char quote = pos < text.length() ? text.charAt(pos) : 0;
        if (quote != '"' && quote != '\'') {
            throw error("Unexpected token in the XML declaration.");
        }
        int end = text.indexOf(quote, pos + 1);
        if (end < 0) {
            throw error("Unexpected end of file.");
        }
        String value = text.substring(pos + 1, end);
        pos = end + 1;
        return value;
    }

    private void expect(char c) {
        if (pos >= text.length() || text.charAt(pos) != c) {
            throw error("'" + (pos < text.length() ? text.charAt(pos) : ' ') + "' is an unexpected token. The expected token is '" + c + "'.");
        }
        pos++;
    }

    private boolean skipSpace() {
        boolean any = false;
        while (pos < text.length() && isSpace(text.charAt(pos))) {
            advance();
            any = true;
        }
        return any;
    }

    private void advance() {
        char c = text.charAt(pos++);
        if (c == '\n' || (c == '\r' && (pos >= text.length() || text.charAt(pos) != '\n'))) {
            line++;
            lineStart = pos;
        }
    }

    private void countLines(int from, int to) {
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (c == '\n' || (c == '\r' && (i + 1 >= text.length() || text.charAt(i + 1) != '\n'))) {
                line++;
                lineStart = i + 1;
            }
        }
    }

    private void checkChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            checkChar(c, i + 1 < value.length() ? value.charAt(i + 1) : 0);
            if (Character.isHighSurrogate(c)) {
                i++;
            }
        }
    }

    private void checkChar(char c, char next) {
        if (Character.isHighSurrogate(c)) {
            if (!Character.isLowSurrogate(next)) {
                throw error("Invalid surrogate pair.");
            }
            return;
        }
        if (!isXmlChar(c)) {
            throw error(String.format("'%c', hexadecimal value 0x%02X, is an invalid character.", c, (int) c));
        }
    }

    private static String normalizeLines(String value) {
        return value.indexOf('\r') < 0 ? value : value.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static boolean isAllSpace(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!isSpace(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    /** XML 1.0 {@code Char}. */
    public static boolean isXmlChar(int c) {
        return c == 0x9 || c == 0xA || c == 0xD || (c >= 0x20 && c <= 0xD7FF) || (c >= 0xE000 && c <= 0xFFFD)
            || (c >= 0x10000 && c <= 0x10FFFF);
    }

    /** XML 1.0 (fifth edition) {@code NameStartChar}, including ':'. */
    public static boolean isNameStart(int c) {
        return c == ':' || (c >= 'A' && c <= 'Z') || c == '_' || (c >= 'a' && c <= 'z') || (c >= 0xC0 && c <= 0xD6)
            || (c >= 0xD8 && c <= 0xF6) || (c >= 0xF8 && c <= 0x2FF) || (c >= 0x370 && c <= 0x37D)
            || (c >= 0x37F && c <= 0x1FFF) || (c >= 0x200C && c <= 0x200D) || (c >= 0x2070 && c <= 0x218F)
            || (c >= 0x2C00 && c <= 0x2FEF) || (c >= 0x3001 && c <= 0xD7FF) || (c >= 0xF900 && c <= 0xFDCF)
            || (c >= 0xFDF0 && c <= 0xFFFD) || (c >= 0x10000 && c <= 0xEFFFF);
    }

    /** XML 1.0 (fifth edition) {@code NameChar}, including ':'. */
    public static boolean isNameChar(int c) {
        return isNameStart(c) || c == '-' || c == '.' || (c >= '0' && c <= '9') || c == 0xB7
            || (c >= 0x300 && c <= 0x36F) || (c >= 0x203F && c <= 0x2040);
    }

    /** Whether the text is a valid XML name without colon ({@code XmlConvert.VerifyNCName}). */
    public static boolean isNcName(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        for (int i = 0; i < name.length(); ) {
            int c = name.codePointAt(i);
            if (c == ':' || (i == 0 ? !isNameStart(c) : !isNameChar(c))) {
                return false;
            }
            i += Character.charCount(c);
        }
        return true;
    }

    private XmlException error(String message) {
        return new XmlException(message, line, pos - lineStart + 1);
    }
}
