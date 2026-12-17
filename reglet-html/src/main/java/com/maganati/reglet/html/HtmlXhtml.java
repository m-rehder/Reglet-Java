package com.maganati.reglet.html;

import com.maganati.reglet.html.internal.HtmlNode;
import com.maganati.reglet.html.internal.HtmlParser;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.xml.XmlParser;

/**
 * Writes HTML as XHTML (ADR-0050): the tree the tolerant parser builds (implied end tags, void elements, unquoted
 * attributes, any case) in XML syntax, so an XML parser reads it.
 */
final class HtmlXhtml {
    private HtmlXhtml() {}

    private static final Pattern CHARSET = Pattern.compile("charset\\s*=\\s*[^;\\s\"']+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    static String write(String html) {
        return write(html, false);
    }

    static String write(String html, boolean utf8) {
        HtmlNode root = HtmlParser.parse(html);
        if (utf8) {
            markUtf8(root);
        }

        StringBuilder output = new StringBuilder("<!DOCTYPE html>\n");
        // XML has one root: what stands beside the html element (text after </html>, a fragment) goes into the body, as
        // a browser puts it there.
        HtmlNode document = root.children.stream().filter(child -> "html".equals(child.name)).findFirst().orElse(null);
        List<HtmlNode> stray = new ArrayList<>();
        for (HtmlNode child : root.children) {
            if (child != document && !(child.isText() && NetChar.isNullOrWhiteSpace(child.text))) {
                stray.add(child);
            }
        }

        if (document == null) {
            output.append("<html><body>");
            for (HtmlNode child : stray) {
                write(child, output, false);
            }

            return output.append("</body></html>").toString();
        }

        HtmlNode body = document.children.stream().filter(child -> "body".equals(child.name)).findFirst().orElse(document);
        body.children.addAll(stray);
        write(document, output, false);
        return output.toString();
    }

    /** The meta tags name UTF-8 ({@code charset}, or the {@code charset} in a content type), as the text is saved. */
    private static void markUtf8(HtmlNode root) {
        Deque<HtmlNode> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            HtmlNode node = stack.pop();
            node.children.forEach(stack::push);
            if (!"meta".equals(node.name)) {
                continue;
            }

            if (node.attribute("charset") != null) {
                node.attributes.put("charset", "utf-8");
            }

            String content = node.attribute("content");
            if (content != null && content.toLowerCase(Locale.ROOT).contains("charset")) {
                node.attributes.put("content", CHARSET.matcher(content).replaceAll("charset=utf-8"));
            }
        }
    }

    // Recursion is bounded by the parser's depth limit (256).
    private static void write(HtmlNode node, StringBuilder output, boolean raw) {
        if (node.isText()) {
            escape(node.text, output, false, raw);
            return;
        }

        String name = node.name;
        if (name.equals("script")) {
            return; // a template runs no script, and its content is not kept by the parser
        }

        // A name XML cannot take (o:p from Word, a prefix without a namespace) keeps its content and loses the tag.
        boolean valid = XmlParser.isNcName(name);
        if (valid) {
            output.append('<').append(name);
            for (Map.Entry<String, String> attribute : node.attributes.entrySet()) {
                if (XmlParser.isNcName(attribute.getKey()) && !attribute.getKey().equals("xmlns")) { // the template's elements stay in no namespace
                    output.append(' ').append(attribute.getKey()).append("=\"");
                    escape(attribute.getValue(), output, true, false);
                    output.append('"');
                }
            }

            if (HtmlParser.VOID.contains(name)) {
                output.append(" />");
                return;
            }

            output.append('>');
        }

        for (HtmlNode child : node.children) {
            write(child, output, raw || name.equals("style"));
        }

        if (valid) {
            output.append("</").append(name).append('>');
        }
    }

    /**
     * Escapes for XML and leaves out characters XML does not allow. In a style sheet {@code >} stays as it is: it is the
     * child combinator, and XML needs only {@code <} and {@code &} escaped.
     */
    private static void escape(String text, StringBuilder output, boolean attribute, boolean raw) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                output.append(c).append(text.charAt(++i));
                continue;
            }

            switch (c) {
                case '&' -> output.append("&amp;");
                case '<' -> output.append("&lt;");
                // "]]>" is not allowed in XML text, not even in a style sheet.
                case '>' -> output.append(raw && !(i >= 2 && text.charAt(i - 1) == ']' && text.charAt(i - 2) == ']') ? ">" : "&gt;");
                case '"' -> output.append(attribute ? "&quot;" : "\"");
                case '\t', '\n', '\r' -> {
                    if (attribute) {
                        output.append("&#").append((int) c).append(';');
                    } else {
                        output.append(c);
                    }
                }
                default -> {
                    if (XmlParser.isXmlChar(c)) {
                        output.append(c);
                    }
                }
            }
        }
    }
}
