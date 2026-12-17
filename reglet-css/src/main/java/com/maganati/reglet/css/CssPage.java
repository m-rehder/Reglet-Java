package com.maganati.reglet.css;

import com.maganati.reglet.Length;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.html.internal.HtmlNode;
import com.maganati.reglet.html.internal.HtmlStyles;
import com.maganati.reglet.html.internal.HtmlStylesheet;
import com.maganati.reglet.internal.NetText;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The page box (CSS Paged Media): the {@code @page} rules of the document's style sheets for print with their selectors,
 * {@code size}, {@code margin} and margin boxes.
 */
final class CssPage {
    /** The names of the sixteen margin boxes (5.2). */
    private static final Set<String> MARGIN_BOXES = Set.of(
        "top-left-corner", "top-left", "top-center", "top-right", "top-right-corner",
        "bottom-left-corner", "bottom-left", "bottom-center", "bottom-right", "bottom-right-corner",
        "left-top", "left-middle", "left-bottom", "right-top", "right-middle", "right-bottom");

    private record Rule(List<CssPageRule> selectors, String body, Map<String, String> boxes) {}

    private CssPage() {}

    /** Whether a word is a CSS identifier that can name a page. */
    static boolean isName(String word) {
        return word.length() <= 256 && word.matches("[A-Za-z_-][A-Za-z0-9_-]*+") && switch (word) {
            case "auto", "inherit", "initial", "unset" -> false;
            default -> true;
        };
    }

    /** The {@code @page} rules, the paper and margins of the pages coming from them and from {@code size} and {@code margins}. */
    static CssPageSetup read(HtmlNode root, PageSize size, PageMargins margins, Consumer<String> warn) {
        var rules = new ArrayList<CssPageRule>();
        for (var rule : rules(root, warn)) {
            var declarations = HtmlStyles.declarations(rule.body);

            // Margin boxes inherit from the page context; its other properties (border, padding, width) belong to the page box.
            var context = new ArrayList<String>();
            for (var part : rule.body.split(";", -1)) {
                var colon = part.indexOf(':');
                if (colon > 0 && CssCascade.isInherited(CssValues.lower(NetText.trim(part.substring(0, colon))))) {
                    context.add(part);
                }
            }

            if (declarations.keySet().stream().anyMatch(property -> property.startsWith("background"))) {
                warn.accept("HTML to PDF: the background of @page is not drawn.");
            }

            var pageBox = declarations.entrySet().stream().filter(declaration -> declaration.getKey().equals("size") || declaration.getKey().startsWith("margin")).toList();
            for (var selector : rule.selectors) {
                rules.add(new CssPageRule(selector.name(), selector.first(), selector.side(), selector.blank(), String.join(";", context), rule.boxes, pageBox));
            }
        }

        var initial = new CssPageBox(size.width().points(), size.height().points(), margins.top().points(), margins.right().points(), margins.bottom().points(), margins.left().points());
        return new CssPageSetup(initial, rules);
    }

    /** A length of a page declaration not below 0, or null. */
    static Double length(String word, double reference) {
        var length = CssValues.length(word, 12, 12);
        return length != null && !length.isAuto() && !length.isNone() && length.value() >= 0 ? (Double) length.resolve(reference) : null;
    }

    /** The width and height a {@code size} value gives, the present ones where it says nothing. */
    static double[] size(List<String> value, double width, double height) {
        var words = new ArrayList<>(value);
        var landscape = words.remove("landscape");
        var portrait = words.remove("portrait");
        if (words.size() == 1 && !words.get(0).equals("auto")) {
            var named = switch (words.get(0)) {
                case "a3" -> PageSize.A3;
                case "a4" -> PageSize.A4;
                case "a5" -> PageSize.A5;
                case "letter" -> PageSize.LETTER;
                case "legal" -> PageSize.LEGAL;
                case "b4" -> new PageSize(Length.fromMillimeters(250), Length.fromMillimeters(353));
                case "b5" -> new PageSize(Length.fromMillimeters(176), Length.fromMillimeters(250));
                case "ledger" -> new PageSize(Length.fromInches(11), Length.fromInches(17));
                default -> null;
            };
            var side = length(words.get(0), 0);
            if (named != null) {
                width = named.width().points();
                height = named.height().points();
            } else if (side != null && side > 0) {
                width = height = side;
            }
        } else if (words.size() == 2) {
            var first = length(words.get(0), 0);
            var second = length(words.get(1), 0);
            if (first != null && second != null && first > 0 && second > 0) {
                width = first;
                height = second;
            }
        }

        return (landscape && width < height) || (portrait && width > height) ? new double[] {height, width} : new double[] {width, height};
    }

    private static int indexOf(String text, String rule, int from) {
        for (var at = text.indexOf('@', from); at >= 0; at = text.indexOf('@', at + 1)) {
            if (text.regionMatches(true, at, rule, 0, rule.length())) {
                return at;
            }
        }

        return -1;
    }

    /** The {@code @page} rules in document order: their selectors, their declarations and the declarations of their margin boxes. */
    private static List<Rule> rules(HtmlNode root, Consumer<String> warn) {
        var css = new StringBuilder();
        var stack = new ArrayDeque<HtmlNode>();
        stack.push(root);
        while (!stack.isEmpty()) {
            var node = stack.pop();
            if ("style".equals(node.name)) {
                var media = node.attribute("media") == null ? "all" : CssValues.lower(node.attribute("media"));
                if (media.contains("print") || media.contains("all")) {
                    css.append(node.textContent()).append('\n');
                }

                continue;
            }

            for (var i = node.children.size() - 1; i >= 0; i--) {
                if (!node.children.get(i).isText()) {
                    stack.push(node.children.get(i));
                }
            }
        }

        var text = screenOnlyRemoved(HtmlStylesheet.stripComments(css.toString()));
        var rules = new ArrayList<Rule>();
        for (var index = indexOf(text, "@page", 0); index >= 0;) {
            var open = text.indexOf('{', index);
            if (open < 0) {
                break;
            }

            var close = close(text, open);
            var selectors = new ArrayList<CssPageRule>();
            for (var part : CssValues.lower(NetText.trim(text.substring(index + 5, open))).split(",", -1)) {
                var selector = selector(NetText.trim(part));
                if (selector != null) {
                    selectors.add(selector);
                } else {
                    warn.accept("HTML to PDF: @page " + NetText.trim(part) + " is not a page selector and is left out.");
                }
            }

            var boxes = new LinkedHashMap<String, String>();
            var declarations = body(text.substring(open + 1, close), boxes, warn);
            if (!selectors.isEmpty()) {
                rules.add(new Rule(selectors, declarations, boxes));
            }

            index = indexOf(text, "@page", close);
        }

        return rules;
    }

    /** The declarations of a rule's body outside its margin boxes, which go to {@code boxes}. */
    private static String body(String body, Map<String, String> boxes, Consumer<String> warn) {
        var declarations = new StringBuilder();
        var i = 0;
        while (i < body.length()) {
            var at = body.indexOf('@', i);
            var open = at < 0 ? -1 : body.indexOf('{', at);
            if (open < 0) {
                declarations.append(body, i, body.length());
                break;
            }

            declarations.append(body, i, at);
            var semicolon = body.indexOf(';', at);
            if (semicolon >= 0 && semicolon < open) {
                // An at-rule without a block ends at its semicolon (CSS error recovery).
                warn.accept("HTML to PDF: " + NetText.trim(body.substring(at, semicolon)) + " inside @page is not a margin box and is left out.");
                i = semicolon + 1;
                continue;
            }

            var name = CssValues.lower(NetText.trim(body.substring(at + 1, open)));
            var close = close(body, open);
            if (MARGIN_BOXES.contains(name)) {
                boxes.merge(name, body.substring(open + 1, close) + ";", String::concat);
            } else {
                warn.accept("HTML to PDF: @" + name + " inside @page is not a margin box and is left out.");
            }

            i = close + 1;
        }

        return declarations.toString();
    }

    /**
     * A page selector (3.2): an optional name, then {@code :first}, {@code :left}, {@code :right} or {@code :blank}; null if it
     * is none.
     */
    private static CssPageRule selector(String text) {
        var parts = text.split(":", -1);
        var name = NetText.trim(parts[0]);
        if (!name.isEmpty() && !isName(name)) {
            return null;
        }

        var first = false;
        var side = 0;
        var blank = false;
        for (var i = 1; i < parts.length; i++) {
            switch (NetText.trim(parts[i])) {
                case "first" -> first = true;
                case "left" -> side = side == 2 ? -1 : 1;
                case "right" -> side = side == 1 ? -1 : 2;
                case "blank" -> blank = true;
                default -> {
                    return null;
                }
            }
        }

        // :left:right selects no page.
        return new CssPageRule(name.isEmpty() ? null : name, first, side, blank || side < 0, "", Map.of(), List.of());
    }

    /** The style sheet without its {@code @media} blocks for other media than print and all. */
    private static String screenOnlyRemoved(String css) {
        var result = new StringBuilder();
        var i = 0;
        while (i < css.length()) {
            var at = indexOf(css, "@media", i);
            var open = at < 0 ? -1 : css.indexOf('{', at);
            if (open < 0) {
                result.append(css, i, css.length());
                break;
            }

            var query = CssValues.lower(css.substring(at + 6, open));
            var keep = query.contains("print") || query.contains("all");
            result.append(css, i, keep ? open + 1 : at);
            i = keep ? open + 1 : close(css, open) + 1;
        }

        return result.toString();
    }

    /** The index of the brace that closes the one at {@code open}, or the end of the text. */
    private static int close(String text, int open) {
        var depth = 0;
        for (var i = open; i < text.length(); i++) {
            depth += text.charAt(i) == '{' ? 1 : text.charAt(i) == '}' ? -1 : 0;
            if (depth == 0) {
                return i;
            }
        }

        return text.length();
    }
}
