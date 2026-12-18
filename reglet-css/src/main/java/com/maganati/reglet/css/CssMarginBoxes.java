package com.maganati.reglet.css;

import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.html.internal.HtmlNode;
import com.maganati.reglet.html.internal.HtmlStyles;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ListNumbers;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetText;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;

/**
 * The margin boxes (CSS Paged Media, 5): the boxes of the {@code @page} rules that apply to a page, each laid out by the CSS
 * layout in its place in the page margins, with {@code counter(page)} and {@code counter(pages)} in its {@code content}. The
 * widths of the top and bottom boxes and the heights of the side boxes follow 5.3.2 from their content's widths; a box is
 * aligned by {@code text-align} and {@code vertical-align} (top, middle, bottom) with the defaults of 5.3. Their text is drawn
 * as an artifact: a pagination of the page, not content of the document.
 */
final class CssMarginBoxes {
    /** The longest value of a named string: a running header, not the text of a whole document drawn on every page. */
    private static final int MAX_STRING_VALUE = 1000;

    private final CssPageSetup setup;
    private final CssFonts fonts;
    private final Consumer<String> warn;
    private final Map<Box, CssWidths> intrinsic = new HashMap<>();
    private final Map<Height, Double> heights = new HashMap<>();
    private final Map<Placed, List<CssOperation>> laidOut = new HashMap<>();

    /** A generated margin box: its name, its declarations and the text of its {@code content}. */
    private record Box(String name, String context, String declarations, String text) {}

    private record Height(Box box, double width) {}

    private record Placed(Box box, double x, double y, double width, double height, double paperHeight) {}

    /** Where a box of a row or column starts and how much of it it takes. */
    private record Place(double start, double size) {}

    /** A named string of an element: its name and value. */
    record NamedString(String name, String value) {}

    /** A {@code string-set} assignment with its page and y on the paper. */
    record PlacedString(int page, double y, CssStringSet set) {}

    CssMarginBoxes(CssPageSetup setup, CssFonts fonts, Consumer<String> warn) {
        this.setup = setup;
        this.fonts = fonts;
        this.warn = warn;
    }

    /**
     * The drawings of the margin boxes of every page: {@code names} are the names of the pages, {@code pageBox} gives the paper
     * and margins of each.
     */
    List<CssOperation> draw(String[] names, List<PlacedString> strings, IntFunction<CssPageBox> pageBox) {
        var result = new ArrayList<CssOperation>();
        if (setup.rules.stream().allMatch(rule -> rule.boxes().isEmpty())) {
            return result;
        }

        // Per page the assignments in document order; the entry value of a name is its last value on the pages before.
        var byPage = new HashMap<Integer, List<PlacedString>>();
        for (var item : strings) {
            byPage.computeIfAbsent(item.page, page -> new ArrayList<>()).add(item);
        }

        var entry = new HashMap<String, String>();
        for (var page = 0; page < names.length; page++) {
            Cancellation.check();
            var paper = pageBox.apply(page);
            var onPage = new ArrayList<>(byPage.getOrDefault(page, List.of()));
            onPage.sort(Comparator.comparingInt(item -> item.set.order()));
            var boxes = boxes(page, names[page], names.length, (name, policy) -> {
                var start = entry.getOrDefault(name, "");
                var found = onPage.stream().filter(item -> item.set.name().equals(name)).toList();
                if (found.isEmpty()) {
                    return start;
                }

                var first = found.get(0);
                return switch (policy) {
                    case "start" -> first.y <= paper.top() + 0.01 ? first.set.value() : start;
                    case "last" -> found.get(found.size() - 1).set.value();
                    case "first-except" -> "";
                    default -> first.set.value();
                };
            });
            for (var item : onPage) {
                entry.put(item.set.name(), item.set.value());
            }

            if (!boxes.isEmpty()) {
                for (var placed : place(boxes, paper)) {
                    if (placed.width > 0 && placed.height > 0) {
                        for (var operation : layOut(placed)) {
                            result.add(operation.withPage(page));
                        }
                    }
                }
            }
        }

        return result;
    }

    /** The places of a page's margin boxes. */
    private List<Placed> place(Map<String, Box> boxes, CssPageBox paper) {
        var placed = new ArrayList<Placed>();
        var width = paper.width();
        var height = paper.height();
        var top = paper.top();
        var right = paper.right();
        var bottom = paper.bottom();
        var left = paper.left();
        add(placed, boxes.get("top-left-corner"), 0, 0, left, top, height);
        add(placed, boxes.get("top-right-corner"), width - right, 0, right, top, height);
        add(placed, boxes.get("bottom-left-corner"), 0, height - bottom, left, bottom, height);
        add(placed, boxes.get("bottom-right-corner"), width - right, height - bottom, right, bottom, height);
        for (var side : List.of("top", "bottom")) {
            var y = side.equals("top") ? 0 : height - bottom;
            var h = side.equals("top") ? top : bottom;
            var row = new Box[] {boxes.get(side + "-left"), boxes.get(side + "-center"), boxes.get(side + "-right")};
            var sizes = variable(row, width - left - right, this::intrinsic);
            for (var i = 0; i < 3; i++) {
                if (row[i] != null) {
                    add(placed, row[i], left + sizes[i].start, y, sizes[i].size, h, height);
                }
            }
        }

        for (var side : List.of("left", "right")) {
            var x = side.equals("left") ? 0 : width - right;
            var w = side.equals("left") ? left : right;
            var column = new Box[] {boxes.get(side + "-top"), boxes.get(side + "-middle"), boxes.get(side + "-bottom")};
            var sizes = variable(column, height - top - bottom, box -> new CssWidths(heightAt(box, w), heightAt(box, w)));
            for (var i = 0; i < 3; i++) {
                if (column[i] != null) {
                    add(placed, column[i], x, top + sizes[i].start, w, sizes[i].size, height);
                }
            }
        }

        return placed;
    }

    private static void add(List<Placed> placed, Box box, double x, double y, double width, double height, double paperHeight) {
        if (box != null) {
            placed.add(new Placed(box, x, y, width, height, paperHeight));
        }
    }

    /** The generated margin boxes of a page: the declarations of the rules that apply, by specificity and then in document order. */
    private Map<String, Box> boxes(int page, String name, int pages, BinaryOperator<String> strings) {
        var rules = setup.rules.stream().filter(rule -> rule.matches(page, name)).sorted(Comparator.comparingInt(CssPageRule::specificity)).toList();
        var context = cascade(rules.stream().map(CssPageRule::context).toList());
        var declarations = new LinkedHashMap<String, List<String>>();
        for (var rule : rules) {
            rule.boxes().forEach((box, body) -> declarations.computeIfAbsent(box, key -> new ArrayList<>()).add(body));
        }

        var boxes = new HashMap<String, Box>();
        declarations.forEach((box, bodies) -> {
            var text = cascade(bodies);
            String given = null;
            for (var declaration : HtmlStyles.allDeclarations(text)) {
                if (declaration.getKey().equals("content")) {
                    given = declaration.getValue();
                }
            }

            var content = content(given, page + 1, pages, strings);
            if (content != null) {
                boxes.put(box, new Box(box, context, text, content));
            }
        });
        return boxes;
    }

    /** Declarations in cascade order: the normal ones, then those marked {@code !important} (without the mark). */
    private static String cascade(List<String> bodies) {
        var normal = new StringBuilder();
        var important = new StringBuilder();
        for (var body : bodies) {
            for (var part : body.split(";", -1)) {
                var mark = part.indexOf('!');
                while (mark >= 0 && !part.regionMatches(true, mark, "!important", 0, 10)) {
                    mark = part.indexOf('!', mark + 1);
                }

                (mark < 0 ? normal.append(part) : important.append(part, 0, mark)).append(';');
            }
        }

        return normal.append(important).toString();
    }

    /**
     * The text of a {@code content} value: strings, {@code counter(page)} and {@code counter(pages)} with a list style and
     * {@code string(name, first | start | last | first-except)} from {@code strings} (may be null); null when the box is not
     * generated (no value, {@code none}, {@code normal}).
     */
    String content(String source, int page, int pages, BinaryOperator<String> strings) {
        var value = source == null ? "" : NetText.trim(source);
        if (value.isEmpty() || value.equals("none") || value.equals("normal")) {
            return null;
        }

        var text = new StringBuilder();
        var i = 0;
        while (i < value.length()) {
            var c = value.charAt(i);
            var close = value.indexOf(')', i);
            var functionEnd = close < 0 ? value.length() : close;
            if (NetChar.isWhiteSpace(c)) {
                i++;
            } else if (c == '"' || c == '\'') {
                i = string(value, i, text);
            } else if (value.regionMatches(true, i, "counter(", 0, 8)) {
                var arguments = Arrays.stream(value.substring(i + 8, functionEnd).split(",", -1)).map(part -> CssValues.lower(NetText.trim(part))).toList();
                var number = switch (arguments.get(0)) {
                    case "page" -> page;
                    case "pages" -> pages;
                    default -> -1;
                };
                if (number >= 0) {
                    text.append(counter(number, arguments.size() > 1 ? arguments.get(1) : "decimal"));
                } else {
                    // shortcut: only the page counters, no counters of the document.
                    warn.accept("HTML to PDF: counter(" + arguments.get(0) + ") in a margin box is not known and left out.");
                }

                i = functionEnd + 1;
            } else if (value.regionMatches(true, i, "string(", 0, 7)) {
                var arguments = Arrays.stream(value.substring(i + 7, functionEnd).split(",", -1)).map(NetText::trim).toList();
                var policy = arguments.size() > 1 ? CssValues.lower(arguments.get(1)) : "first";
                switch (policy) {
                    case "first", "start", "last", "first-except" -> text.append(strings == null ? "" : strings.apply(arguments.get(0), policy));
                    default -> warn.accept("HTML to PDF: string(" + value.substring(i + 7, functionEnd) + ") in a margin box has an unknown keyword and is left out.");
                }

                i = functionEnd + 1;
            } else {
                // attr(), counters() and the others: left out.
                var end = i;
                while (end < value.length() && " \"'".indexOf(value.charAt(end)) < 0) {
                    end++;
                }

                var open = value.indexOf('(', i);
                end = close >= 0 && close >= end - 1 && open >= 0 && open < end ? close + 1 : end;
                warn.accept("HTML to PDF: " + value.substring(i, end) + " in the content of a margin box is not supported and left out.");
                i = Math.max(end, i + 1);
            }
        }

        return text.toString();
    }

    /**
     * The assignments of a {@code string-set} value (CSS GCPM 1.1): per name the strings, {@code content()} (the text of the
     * element, white space collapsed) and {@code attr()} joined. Other parts are reported and left out.
     */
    static List<NamedString> stringSets(String value, HtmlNode element, Consumer<String> warn) {
        var result = new ArrayList<NamedString>();
        for (var assignment : topLevel(value, ',')) {
            var parts = topLevel(assignment, ' ');
            if (parts.isEmpty() || !CssPage.isName(CssValues.lower(parts.get(0)))) {
                warn.accept("HTML to PDF: string-set: " + assignment + " is not a valid assignment and left out.");
                continue;
            }

            var text = new StringBuilder();
            for (var part : parts.subList(1, parts.size())) {
                if (text.length() >= MAX_STRING_VALUE) {
                    break;
                }

                var lower = CssValues.lower(part).replace(" ", "");
                if (part.startsWith("\"") || part.startsWith("'")) {
                    string(part, 0, text);
                } else if (lower.equals("content()") || lower.equals("content(text)")) {
                    text.append(String.join(" ", NetText.splitWhitespace(element.textContent())));
                } else if (lower.startsWith("attr(") && lower.endsWith(")")) {
                    var attribute = element.attribute(NetText.trim(part.substring(5, part.length() - 1)));
                    text.append(attribute == null ? "" : attribute);
                } else {
                    // shortcut: content(before|after|marker|first-letter) and counters are not evaluated.
                    warn.accept("HTML to PDF: " + part + " in string-set is not supported and left out.");
                }
            }

            if (text.length() > MAX_STRING_VALUE) {
                warn.accept("HTML to PDF: the value of string-set " + parts.get(0) + " is cut to " + MAX_STRING_VALUE + " characters.");
                text.setLength(MAX_STRING_VALUE);
            }

            result.add(new NamedString(parts.get(0), text.toString()));
        }

        return result;
    }

    /** The parts of a value split at {@code separator} outside strings and parentheses, empty ones dropped. */
    private static List<String> topLevel(String value, char separator) {
        var parts = new ArrayList<String>();
        var start = 0;
        var depth = 0;
        var quote = 0;
        for (var i = 0; i <= value.length(); i++) {
            var c = i < value.length() ? value.charAt(i) : separator;
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }

                if (i < value.length()) {
                    continue;
                }
            }

            if ((c == '"' || c == '\'') && i < value.length()) {
                quote = c;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
            } else if (((c == separator || (separator == ' ' && NetChar.isWhiteSpace(c))) && depth == 0) || i == value.length()) {
                var part = NetText.trim(value.substring(start, Math.min(i, value.length())));
                if (!part.isEmpty()) {
                    parts.add(part);
                }

                start = i + 1;
            }
        }

        return parts;
    }

    /** A CSS string from its opening quote, its escapes resolved; returns the index after it. */
    private static int string(String value, int start, StringBuilder text) {
        var quote = value.charAt(start);
        var i = start + 1;
        while (i < value.length() && value.charAt(i) != quote) {
            if (value.charAt(i) != '\\') {
                text.append(value.charAt(i++));
                continue;
            }

            // A backslash at the end of the input is dropped.
            i++;
            var hex = 0;
            while (hex < 6 && i + hex < value.length() && NetChar.isAsciiHexDigit(value.charAt(i + hex))) {
                hex++;
            }

            if (hex > 0) {
                var code = Integer.parseInt(value.substring(i, i + hex), 16);
                text.appendCodePoint(code > 0 && code <= 0x10FFFF && !(code >= 0xD800 && code <= 0xDFFF) ? code : 0xFFFD);
                i += hex;
                if (i < value.length() && value.charAt(i) == ' ') {
                    i++;
                }
            } else if (i < value.length()) {
                text.append(value.charAt(i++));
            }
        }

        return i + 1;
    }

    /** A page number in a list style. */
    private static String counter(int number, String style) {
        var roman = number > 0 && number < 4000;
        return switch (style) {
            case "none" -> "";
            case "decimal-leading-zero" -> CssMarkers.leadingZero(number);
            case "lower-roman" -> roman ? ListNumbers.format(number, ListNumberFormat.LOWER_ROMAN) : Integer.toString(number);
            case "upper-roman" -> roman ? ListNumbers.format(number, ListNumberFormat.UPPER_ROMAN) : Integer.toString(number);
            case "lower-alpha", "lower-latin" -> number > 0 ? ListNumbers.format(number, ListNumberFormat.LOWER_LETTER) : Integer.toString(number);
            case "upper-alpha", "upper-latin" -> number > 0 ? ListNumbers.format(number, ListNumberFormat.UPPER_LETTER) : Integer.toString(number);
            default -> Integer.toString(number);
        };
    }

    /**
     * The sizes of three boxes in a row (or column) of the margin (5.3.2): without a middle box the two at the ends share the
     * room by their content; with one, the middle box is centred and the two others take what is left on each side.
     */
    private static Place[] variable(Box[] boxes, double room, Function<Box, CssWidths> measure) {
        var sizes = new CssWidths[3];
        for (var i = 0; i < 3; i++) {
            sizes[i] = boxes[i] == null ? new CssWidths(0, 0) : measure.apply(boxes[i]);
        }

        if (boxes[1] == null) {
            var first = share(sizes[0], sizes[2], room, boxes[0] != null, boxes[2] != null);
            var last = boxes[2] == null ? 0 : boxes[0] == null ? room : room - first;
            return new Place[] {new Place(0, first), new Place(0, 0), new Place(room - last, last)};
        }

        // The middle box against an imagined box twice as wide as the wider of the other two.
        var side = new CssWidths(Math.max(sizes[0].min(), sizes[2].min()) * 2, Math.max(sizes[0].max(), sizes[2].max()) * 2);
        var middle = share(sizes[1], side, room, true, boxes[0] != null || boxes[2] != null);
        var rest = (room - middle) / 2;
        return new Place[] {new Place(0, rest), new Place(rest, middle), new Place(room - rest, rest)};
    }

    /**
     * What the first of two boxes sharing a room takes (5.3.2.2): by their max-content widths when both fit, else by the room
     * between min and max, else by their min-content widths.
     */
    private static double share(CssWidths first, CssWidths last, double room, boolean hasFirst, boolean hasLast) {
        if (!hasLast || !hasFirst) {
            return hasLast ? 0 : room;
        }

        if (first.max() + last.max() <= room) {
            return part(first.max(), room - first.max() - last.max(), first.max(), last.max());
        }

        if (first.min() + last.min() <= room) {
            return part(first.min(), room - first.min() - last.min(), first.max() - first.min(), last.max() - last.min());
        }

        return first.min() + last.min() > 0 ? room * first.min() / (first.min() + last.min()) : room / 2;
    }

    private static double part(double size, double extra, double weight, double otherWeight) {
        return size + (weight + otherWeight > 0 ? extra * weight / (weight + otherWeight) : extra / 2);
    }

    /** The default {@code text-align} of a margin box (5.3, table of the margin boxes). */
    private static String textAlign(String name) {
        return switch (name) {
            case "top-left-corner", "bottom-left-corner", "top-right", "bottom-right" -> "right";
            case "top-right-corner", "bottom-right-corner", "top-left", "bottom-left" -> "left";
            default -> "center";
        };
    }

    /** The {@code vertical-align} of a margin box, its default when it gives none of top, middle and bottom. */
    private static String verticalAlign(Box box) {
        String keyword = null;
        for (var declaration : HtmlStyles.allDeclarations(box.declarations)) {
            var value = CssValues.lower(declaration.getValue());
            if (declaration.getKey().equals("vertical-align") && (value.equals("top") || value.equals("middle") || value.equals("bottom"))) {
                keyword = value;
            }
        }

        return keyword != null ? keyword : switch (box.name) {
            case "left-top", "right-top" -> "top";
            case "left-bottom", "right-bottom" -> "bottom";
            default -> "middle";
        };
    }

    private static HtmlNode element(HtmlNode parent, String name, String style) {
        var node = new HtmlNode(name, parent);
        node.attributes.put("style", style);
        parent.children.add(node);
        return node;
    }

    /** The box tree of a margin box: its own block inside a page context without margins. */
    private CssBlock build(Box box) {
        var root = new HtmlNode("#root", null);
        var html = element(root, "html", "margin:0;padding:0;border:0");
        var body = element(html, "body", "margin:0;padding:0;border:0;" + box.context);

        // A margin box is a block of its own in the page context.
        var div = element(body, "div", "text-align:" + textAlign(box.name) + ";" + box.declarations
            + ";display:block;position:static;float:none;width:auto;height:auto;min-height:0;max-height:none");
        div.children.add(HtmlNode.text(box.text, div));
        return new CssBoxBuilder(warn).build(root);
    }

    /** The margin box's own block in its tree. */
    private static CssBlock own(CssBlock root) {
        var stack = new ArrayDeque<CssBlock>();
        stack.push(root);
        while (!stack.isEmpty()) {
            var current = stack.pop();
            if ("div".equals(current.element)) {
                return current;
            }

            current.children.forEach(stack::push);
        }

        return root;
    }

    private CssLayout layout(double top, double paperHeight) {
        return new CssLayout(fonts, (page, name) -> new CssPageBox(1, paperHeight, top, 0, paperHeight - top - 1_000_000, 0), warn);
    }

    /** The min-content and max-content widths of a margin box with its margins, borders and padding. */
    private CssWidths intrinsic(Box box) {
        return intrinsic.computeIfAbsent(box, key -> layout(0, 0).outerIntrinsic(own(build(box))));
    }

    /** The height a margin box's content takes at a width, with its margins, borders and padding. */
    private double heightAt(Box box, double width) {
        return heights.computeIfAbsent(new Height(box, width), key -> {
            var layout = layout(0, 0);
            layout.layout(build(box), 0, width);
            return layout.height();
        });
    }

    /** The drawings of a margin box in its place: its height filled, its content aligned by {@code vertical-align}. */
    private List<CssOperation> layOut(Placed placed) {
        var known = laidOut.get(placed);
        if (known != null) {
            return known;
        }

        var width = placed.width;
        var root = build(placed.box);
        var style = own(root).style;
        var edges = style.margin[0].resolve(width) + style.margin[2].resolve(width) + style.border[0].used() + style.border[2].used()
            + style.padding[0].resolve(width) + style.padding[2].resolve(width);
        var content = heightAt(placed.box, width) - edges;
        var inner = Math.max(0, placed.height - edges);
        var offset = switch (verticalAlign(placed.box)) {
            case "middle" -> Math.max(0, (inner - content) / 2);
            case "bottom" -> Math.max(0, inner - content);
            default -> 0;
        };

        // The box fills the height of its place; the content moves down by the padding it gains above.
        style.borderBox = false;
        style.padding[0] = CssLength.points(style.padding[0].resolve(width) + offset);
        style.height = CssLength.points(Math.max(0, inner - offset));
        var layout = layout(placed.y, placed.paperHeight);
        layout.layout(root, placed.x, width);
        var operations = layout.operations().stream().filter(operation -> operation.page() == 0)
            .map(operation -> operation.withDraw(CssOperation.artifact(operation.draw()))).toList();
        laidOut.put(placed, operations);
        return operations;
    }
}
