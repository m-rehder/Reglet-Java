package com.maganati.reglet.html.internal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.NetChar;

/**
 * A tolerant HTML tokenizer and tree builder (ADR-0032): implied end tags for the elements that have them, void
 * elements, raw text elements, character references. It builds the tree without recursion and never reads anything
 * from outside the string.
 */
public final class HtmlParser {
    private HtmlParser() {}

    /** The deepest nesting of the tree; deeper elements are attached to the deepest one. */
    public static final int MAX_DEPTH = 256;

    public static final Set<String> VOID = Set.of(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr");

    private static final Set<String> RAW_TEXT = Set.of("script", "style", "textarea", "title");

    private static final Set<String> CLOSES_PARAGRAPH = Set.of(
        "p", "div", "ul", "ol", "dl", "table", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "blockquote", "hr", "form", "fieldset",
        "section", "article", "aside", "header", "footer", "nav", "main", "figure", "address", "center", "details");

    private static final Set<String> PARAGRAPH_BOUNDARY = Set.of(
        "td", "th", "table", "li", "body", "html", "blockquote", "div", "section", "article", "aside", "header", "footer", "nav",
        "main", "figure", "center", "details", "form", "fieldset", "dd", "dt", "caption");

    public static HtmlNode parse(String html) {
        return parse(html, 5_000_000);
    }

    private static boolean isNameCharacter(char c) {
        return Character.isLetterOrDigit(c) || c == '-' || c == ':';
    }

    public static HtmlNode parse(String html, int maxNodes) {
        HtmlNode root = new HtmlNode("#root", null);
        List<HtmlNode> open = new ArrayList<>();
        open.add(root);
        int nodes = 0;
        int i = 0;
        StringBuilder text = new StringBuilder();

        while (i < html.length()) {
            if (++nodes > maxNodes) {
                throw new DocumentValidationException("The HTML document has too many elements.", "input");
            }

            char c = html.charAt(i);
            if (c != '<') {
                int next = html.indexOf('<', i);
                if (next < 0) {
                    next = html.length();
                }
                text.append(html, i, next);
                i = next;
                continue;
            }

            if (html.startsWith("<!--", i)) {
                int end = html.indexOf("-->", i + 4);
                i = end < 0 ? html.length() : end + 3;
                continue;
            }

            if (i + 1 < html.length() && (html.charAt(i + 1) == '!' || html.charAt(i + 1) == '?')) {
                int end = html.indexOf('>', i);
                i = end < 0 ? html.length() : end + 1;
                continue;
            }

            if (i + 1 < html.length() && html.charAt(i + 1) == '/') {
                int j = i + 2;
                int nameStart = j;
                while (j < html.length() && isNameCharacter(html.charAt(j))) {
                    j++;
                }

                if (j == nameStart) {
                    text.append('<');
                    i++;
                    continue;
                }

                String name = html.substring(nameStart, j).toLowerCase(Locale.ROOT);
                int close = html.indexOf('>', j);
                i = close < 0 ? html.length() : close + 1;
                flushText(open, text);
                for (int k = open.size() - 1; k > 0; k--) {
                    if (name.equals(open.get(k).name)) {
                        open.subList(k, open.size()).clear();
                        break;
                    }
                }
                continue;
            }

            if (i + 1 >= html.length() || !Character.isLetter(html.charAt(i + 1))) {
                text.append('<');
                i++;
                continue;
            }

            // A start tag.
            flushText(open, text);
            int p = i + 1;
            int start = p;
            while (p < html.length() && isNameCharacter(html.charAt(p))) {
                p++;
            }

            String tag = html.substring(start, p).toLowerCase(Locale.ROOT);
            Map<String, String> attributes = new LinkedHashMap<>();
            boolean selfClosing = false;
            while (p < html.length() && html.charAt(p) != '>') {
                if (NetChar.isWhiteSpace(html.charAt(p))) {
                    p++;
                    continue;
                }

                if (html.charAt(p) == '/') {
                    selfClosing = true;
                    p++;
                    continue;
                }

                selfClosing = false;
                int attributeStart = p;
                while (p < html.length() && !NetChar.isWhiteSpace(html.charAt(p)) && html.charAt(p) != '=' && html.charAt(p) != '>' && html.charAt(p) != '/') {
                    p++;
                }

                String attributeName = html.substring(attributeStart, p).toLowerCase(Locale.ROOT);
                while (p < html.length() && NetChar.isWhiteSpace(html.charAt(p))) {
                    p++;
                }

                String value = "";
                if (p < html.length() && html.charAt(p) == '=') {
                    p++;
                    while (p < html.length() && NetChar.isWhiteSpace(html.charAt(p))) {
                        p++;
                    }

                    if (p < html.length() && (html.charAt(p) == '"' || html.charAt(p) == '\'')) {
                        char quote = html.charAt(p++);
                        int valueEnd = html.indexOf(quote, p);
                        if (valueEnd < 0) {
                            valueEnd = html.length();
                        }
                        value = html.substring(p, valueEnd);
                        p = Math.min(html.length(), valueEnd + 1);
                    } else {
                        int valueStart = p;
                        while (p < html.length() && !NetChar.isWhiteSpace(html.charAt(p)) && html.charAt(p) != '>') {
                            p++;
                        }
                        value = html.substring(valueStart, p);
                    }
                }

                if (!attributeName.isEmpty() && !attributes.containsKey(attributeName)) {
                    attributes.put(attributeName, decodeReferences(value));
                }
            }

            i = p < html.length() ? p + 1 : html.length();

            implyEndTags(open, tag);
            HtmlNode parent = open.get(open.size() - 1);
            HtmlNode element = new HtmlNode(tag, parent);
            element.attributes.putAll(attributes);
            parent.children.add(element);
            if (RAW_TEXT.contains(tag) && !selfClosing) {
                int closeTag = indexOfIgnoreCase(html, "</" + tag, i);
                int contentEnd = closeTag < 0 ? html.length() : closeTag;
                if (tag.equals("title") || tag.equals("textarea")) {
                    element.children.add(HtmlNode.text(decodeReferences(html.substring(i, contentEnd)), element));
                } else if (tag.equals("style")) {
                    element.children.add(HtmlNode.text(html.substring(i, contentEnd), element));
                }

                int after = closeTag < 0 ? -1 : html.indexOf('>', closeTag);
                i = after < 0 ? html.length() : after + 1;
                continue;
            }

            if (!VOID.contains(tag) && !selfClosing && open.size() < MAX_DEPTH) {
                open.add(element);
            }
        }

        flushText(open, text);
        return root;
    }

    /** {@code IndexOf(value, start, OrdinalIgnoreCase)} for an ASCII needle. */
    private static int indexOfIgnoreCase(String text, String value, int start) {
        for (int index = start; index + value.length() <= text.length(); index++) {
            if (text.regionMatches(true, index, value, 0, value.length())) {
                return index;
            }
        }
        return -1;
    }

    private static void flushText(List<HtmlNode> open, StringBuilder text) {
        if (text.isEmpty()) {
            return;
        }
        HtmlNode parent = open.get(open.size() - 1);
        parent.children.add(HtmlNode.text(decodeReferences(text.toString()), parent));
        text.setLength(0);
    }

    private static int find(List<HtmlNode> open, Predicate<String> match, Predicate<String> stop) {
        for (int k = open.size() - 1; k > 0; k--) {
            String name = open.get(k).name;
            if (match.test(name)) {
                return k;
            }
            if (stop.test(name)) {
                return -1;
            }
        }
        return -1;
    }

    private static void closeTo(List<HtmlNode> open, int index) {
        if (index > 0) {
            open.subList(index, open.size()).clear();
        }
    }

    private static void implyEndTags(List<HtmlNode> open, String tag) {
        if (CLOSES_PARAGRAPH.contains(tag)) {
            closeTo(open, find(open, name -> name.equals("p"), PARAGRAPH_BOUNDARY::contains));
        }

        switch (tag) {
            case "li" -> closeTo(open, find(open, name -> name.equals("li"), name -> Set.of("ul", "ol", "table").contains(name)));
            case "dt", "dd" -> closeTo(open, find(open, name -> name.equals("dt") || name.equals("dd"), name -> name.equals("dl")));
            case "td", "th" -> closeTo(open, find(open, name -> name.equals("td") || name.equals("th"), name -> name.equals("tr") || name.equals("table")));
            case "tr" -> closeTo(open, find(open, name -> name.equals("tr"), name -> Set.of("table", "thead", "tbody", "tfoot").contains(name)));
            case "thead", "tbody", "tfoot" -> closeTo(open, find(open, name -> Set.of("thead", "tbody", "tfoot").contains(name), name -> name.equals("table")));
            case "option" -> closeTo(open, find(open, name -> name.equals("option"), name -> name.equals("select")));
            default -> { }
        }
    }

    private static final String[] LATIN1 = {
        "nbsp", "iexcl", "cent", "pound", "curren", "yen", "brvbar", "sect", "uml", "copy", "ordf", "laquo", "not", "shy", "reg", "macr",
        "deg", "plusmn", "sup2", "sup3", "acute", "micro", "para", "middot", "cedil", "sup1", "ordm", "raquo", "frac14", "frac12", "frac34", "iquest",
        "Agrave", "Aacute", "Acirc", "Atilde", "Auml", "Aring", "AElig", "Ccedil", "Egrave", "Eacute", "Ecirc", "Euml", "Igrave", "Iacute", "Icirc", "Iuml",
        "ETH", "Ntilde", "Ograve", "Oacute", "Ocirc", "Otilde", "Ouml", "times", "Oslash", "Ugrave", "Uacute", "Ucirc", "Uuml", "Yacute", "THORN", "szlig",
        "agrave", "aacute", "acirc", "atilde", "auml", "aring", "aelig", "ccedil", "egrave", "eacute", "ecirc", "euml", "igrave", "iacute", "icirc", "iuml",
        "eth", "ntilde", "ograve", "oacute", "ocirc", "otilde", "ouml", "divide", "oslash", "ugrave", "uacute", "ucirc", "uuml", "yacute", "thorn", "yuml",
    };

    private static final Map<String, String> NAMED = buildNamed();

    private static Map<String, String> buildNamed() {
        Map<String, String> map = new HashMap<>();
        String[] pairs = {
            "amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'",
            "ndash", "–", "mdash", "—", "lsquo", "‘", "rsquo", "’", "sbquo", "‚",
            "ldquo", "“", "rdquo", "”", "bdquo", "„", "dagger", "†", "Dagger", "‡",
            "bull", "•", "hellip", "…", "permil", "‰", "lsaquo", "‹", "rsaquo", "›",
            "euro", "€", "trade", "™", "larr", "←", "uarr", "↑", "rarr", "→", "darr", "↓",
            "harr", "↔", "minus", "−", "ensp", " ", "emsp", " ", "thinsp", " ",
            "zwnj", "‌", "zwj", "‍", "infin", "∞", "ne", "≠", "le", "≤", "ge", "≥",
            "asymp", "≈", "sum", "∑", "radic", "√", "alpha", "α", "beta", "β", "gamma", "γ",
            "delta", "δ", "mu", "μ", "pi", "π", "sigma", "σ", "omega", "ω", "Omega", "Ω",
        };
        for (int k = 0; k < pairs.length; k += 2) {
            map.put(pairs[k], pairs[k + 1]);
        }
        for (int k = 0; k < LATIN1.length; k++) {
            map.put(LATIN1[k], String.valueOf((char) (160 + k)));
        }
        return map;
    }

    /** int.TryParse with NumberStyles.None (decimal) or HexNumber (white space around hex digits); null on failure. */
    private static Integer parseCode(String digits, boolean hex) {
        String text = digits;
        if (hex) {
            int start = 0;
            int end = text.length();
            while (start < end && isNetWhite(text.charAt(start))) {
                start++;
            }
            while (end > start && isNetWhite(text.charAt(end - 1))) {
                end--;
            }
            text = text.substring(start, end);
        }
        if (text.isEmpty()) {
            return null;
        }
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            boolean ok = hex ? Character.digit(c, 16) >= 0 && c < 128 : c >= '0' && c <= '9';
            if (!ok) {
                return null;
            }
        }
        try {
            // HexNumber reads up to 8 hex digits as the bits of an int (FFFFFFFF = -1); more overflow.
            return hex ? (text.replaceFirst("^0+(?=.)", "").length() > 8 ? null : (int) Long.parseLong(text, 16)) : Integer.valueOf(Integer.parseInt(text));
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    private static boolean isNetWhite(char c) {
        return c == ' ' || (c >= '\t' && c <= '\r');
    }

    /** Replaces character references (numeric and the named ones above); an unknown one stays as written. */
    public static String decodeReferences(String text) {
        if (text.indexOf('&') < 0) {
            return text;
        }

        StringBuilder builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) != '&') {
                builder.append(text.charAt(i));
                continue;
            }

            int end = text.indexOf(';', i + 1);
            if (end < 0 || end - i > 32) {
                builder.append('&');
                continue;
            }

            String body = text.substring(i + 1, end);
            String replacement = null;
            if (body.length() > 1 && body.charAt(0) == '#') {
                boolean hex = body.charAt(1) == 'x' || body.charAt(1) == 'X';
                Integer code = parseCode(hex ? body.substring(2) : body.substring(1), hex);
                if (code != null && code > 0 && code <= 0x10FFFF && !(code >= 0xD800 && code <= 0xDFFF)) {
                    replacement = Character.toString(code);
                }
            } else {
                replacement = NAMED.get(body);
            }

            if (replacement == null) {
                builder.append('&');
                continue;
            }

            builder.append(replacement);
            i = end;
        }

        return builder.toString();
    }
}
