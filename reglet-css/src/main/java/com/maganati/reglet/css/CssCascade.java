package com.maganati.reglet.css;

import com.maganati.reglet.Color;
import com.maganati.reglet.html.internal.HtmlNode;
import com.maganati.reglet.html.internal.HtmlStyles;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetText;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The cascade: the default style sheet of a browser, the presentational attributes of HTML and the author's declarations (the
 * rules of {@code <style>} already merged into each element's {@code style}), in that order, over the properties inherited from
 * the parent.
 */
final class CssCascade {
    private record Declaration(String property, String value) {}

    private static final Map<String, String> DEFAULTS = new HashMap<>();

    // The default style sheet, after the one of the HTML standard and as Chrome prints it.
    static {
        defaults("display:block",
            "html", "article", "aside", "details", "div", "footer", "header", "hgroup", "main", "nav",
            "section", "summary", "form", "figcaption", "legend", "dt");
        defaults("display:block;margin:8px", "body");
        defaults("display:none",
            "head", "title", "style", "script", "meta", "link", "template", "noscript", "base", "area",
            "map", "param", "datalist", "dialog");
        defaults("display:block;font-style:italic", "address");
        defaults("display:block;text-align:center", "center");
        defaults("display:block;margin:1em 0", "p", "dl");
        defaults("display:block;margin:1em 40px", "blockquote", "figure");
        defaults("display:block;margin-left:40px", "dd");
        defaults("display:block;margin:0 2px;padding:0.35em 0.75em 0.625em;border:2px groove #c0c0c0", "fieldset");
        defaults("display:block;font-family:monospace;white-space:pre;margin:1em 0", "pre", "listing", "xmp");
        defaults("display:block;font-family:monospace;white-space:pre", "plaintext");
        defaults("display:block;margin:0.5em auto;border:1px inset #808080", "hr");
        defaults("display:block;font-size:2em;font-weight:bold;margin:0.67em 0", "h1");
        defaults("display:block;font-size:1.5em;font-weight:bold;margin:0.83em 0", "h2");
        defaults("display:block;font-size:1.17em;font-weight:bold;margin:1em 0", "h3");
        defaults("display:block;font-weight:bold;margin:1.33em 0", "h4");
        defaults("display:block;font-size:0.83em;font-weight:bold;margin:1.67em 0", "h5");
        defaults("display:block;font-size:0.67em;font-weight:bold;margin:2.33em 0", "h6");
        defaults("display:block;margin:1em 0;padding-left:40px;list-style-type:disc", "ul", "menu", "dir");
        defaults("display:block;margin:1em 0;padding-left:40px;list-style-type:decimal", "ol");
        defaults("display:list-item", "li");
        defaults("display:table;border-collapse:separate;border-spacing:2px;text-indent:0", "table");
        defaults("display:table-caption;text-align:center", "caption");
        defaults("display:table-header-group;vertical-align:middle", "thead");
        defaults("display:table-row-group;vertical-align:middle", "tbody");
        defaults("display:table-footer-group;vertical-align:middle", "tfoot");
        defaults("display:table-row;vertical-align:middle", "tr");
        defaults("display:table-cell;padding:1px;vertical-align:inherit", "td");
        defaults("display:table-cell;padding:1px;vertical-align:inherit;font-weight:bold;text-align:center", "th");
        defaults("display:table-column", "col");
        defaults("display:table-column-group", "colgroup");
        defaults("font-weight:bold", "b", "strong");
        defaults("font-style:italic", "i", "em", "cite", "var", "dfn");
        defaults("text-decoration:underline", "u", "ins");
        defaults("text-decoration:line-through", "s", "strike", "del");
        defaults("font-family:monospace", "code", "kbd", "samp", "tt");
        defaults("font-size:smaller", "small");
        defaults("font-size:larger", "big");
        defaults("vertical-align:sub;font-size:smaller", "sub");
        defaults("vertical-align:super;font-size:smaller", "sup");
        defaults("background-color:yellow;color:black", "mark");
        defaults("white-space:nowrap", "nobr");
    }

    private static final Set<String> LIST_STYLES = Set.of("disc", "circle", "square", "decimal", "decimal-leading-zero", "lower-alpha", "lower-latin",
        "upper-alpha", "upper-latin", "lower-roman", "upper-roman", "lower-greek", "none");

    private static final CssStyle INITIAL = new CssStyle();

    private CssCascade() {}

    private static void defaults(String style, String... elements) {
        for (var element : elements) {
            DEFAULTS.put(element, style);
        }
    }

    /** The style of an element, from its parent's. */
    static CssStyle compute(HtmlNode element, CssStyle parent, double rootFontSize, Consumer<String> warn) {
        var name = element.name;
        var declarations = new ArrayList<Declaration>();
        HtmlStyles.allDeclarations(DEFAULTS.get(name)).forEach(pair -> declarations.add(new Declaration(pair.getKey(), pair.getValue())));
        contextual(element, declarations);
        presentational(element, declarations);
        author(HtmlStyles.allDeclarations(element.attribute("style")), declarations);
        if (element.attribute("hidden") != null) {
            declarations.add(new Declaration("display", "none"));
        }

        var style = parent.inherit();

        // The font size first: the em of every other value of the element is its own font size.
        for (var declaration : declarations) {
            if (declaration.property.equals("font-size") || declaration.property.equals("font")) {
                apply(style, parent, declaration.property, declaration.value, rootFontSize, warn, true);
            }
        }

        // Only the last declaration of a property reports what it leaves out, not those it replaces.
        var last = new HashMap<String, Integer>();
        for (var i = 0; i < declarations.size(); i++) {
            last.put(declarations.get(i).property, i);
        }

        Consumer<String> quiet = message -> {};
        for (var i = 0; i < declarations.size(); i++) {
            var declaration = declarations.get(i);
            if (!declaration.property.equals("font-size")) {
                apply(style, parent, declaration.property, declaration.value, rootFontSize, last.get(declaration.property) == i ? warn : quiet, false);
            }
        }

        for (var side = 0; side < 4; side++) {
            if (style.border[side].color() == null && !style.border[side].transparent()) {
                style.border[side] = style.border[side].withPaint(new CssPaint(style.color));
            }
        }

        // An inline box sits on the baseline its parent's box was moved to (a link inside <sup>).
        if (style.display == CssDisplay.INLINE) {
            style.baselineShift += parent.baselineShift;
        }

        return style;
    }

    /**
     * Adds the author's declarations, also several of one property: an invalid value leaves the one before it. A keyword like
     * {@code initial} is always valid, so the author's values before it go.
     */
    private static void author(List<Map.Entry<String, String>> author, List<Declaration> declarations) {
        var start = new HashMap<String, Integer>();
        for (var i = 0; i < author.size(); i++) {
            switch (CssValues.lower(author.get(i).getValue())) {
                case "inherit", "initial", "unset", "revert", "revert-layer" -> start.put(author.get(i).getKey(), i);
                default -> {}
            }
        }

        for (var i = 0; i < author.size(); i++) {
            if (i >= start.getOrDefault(author.get(i).getKey(), 0)) {
                declarations.add(new Declaration(author.get(i).getKey(), author.get(i).getValue()));
            }
        }
    }

    /** The style of the root above {@code html}: the initial values, a 16 px serif font. */
    static CssStyle root() {
        var style = new CssStyle();
        style.display = CssDisplay.BLOCK;
        return style;
    }

    private static boolean isList(String name) {
        return name != null && switch (name) {
            case "ul", "ol", "menu", "dir" -> true;
            default -> false;
        };
    }

    /** The rules of the default style sheet that depend on the attributes or the ancestors: links, table cells, nested lists. */
    private static void contextual(HtmlNode element, List<Declaration> declarations) {
        if (element.name.equals("td") || element.name.equals("th")) {
            cellAttributes(element, declarations);
            return;
        }

        if (element.name.equals("a") && element.attribute("href") != null) {
            declarations.add(new Declaration("color", "#0000ee"));
            declarations.add(new Declaration("text-decoration", "underline"));
        }

        if (!isList(element.name)) {
            return;
        }

        var depth = 0;
        for (var ancestor = element.parent; ancestor != null; ancestor = ancestor.parent) {
            if (isList(ancestor.name)) {
                depth++;
            }
        }

        if (depth > 0) {
            declarations.add(new Declaration("margin-top", "0"));
            declarations.add(new Declaration("margin-bottom", "0"));

            // As Chrome's default style sheet: a bullet list inside any list takes circles, inside two lists squares.
            if (!element.name.equals("ol")) {
                declarations.add(new Declaration("list-style-type", depth == 1 ? "circle" : "square"));
            }
        }
    }

    /** The attributes of the table a cell belongs to that style the cell: {@code border} and {@code cellpadding}. */
    private static void cellAttributes(HtmlNode cell, List<Declaration> declarations) {
        var table = cell.parent;
        while (table != null && !"table".equals(table.name)) {
            table = table.parent;
        }

        if (table == null) {
            return;
        }

        var border = table.attribute("border");
        if (border != null && tableBorder(border) > 0) {
            declarations.add(new Declaration("border", "1px inset gray"));
        }

        var padding = pixels(table.attribute("cellpadding"));
        if (padding != null) {
            declarations.add(new Declaration("padding", padding));
        }
    }

    /** The width of a table's {@code border} attribute in pixels (an empty value is 1). */
    private static int tableBorder(String value) {
        var text = NetText.trim(value);
        var width = HtmlStyles.digits(text);
        return width != null ? Math.min(width, 1000) : text.isEmpty() ? 1 : 0;
    }

    /** A length attribute as CSS: pixels with or without their unit, or a percentage; null for anything else. */
    private static String pixels(String value) {
        if (value == null) {
            return null;
        }

        var text = NetText.trim(value);
        var number = CssValues.number(text.replaceFirst("p*+x*+$", ""));
        return number != null ? NetFormat.roundTrip(number) + "px" : text.endsWith("%") ? text : null;
    }

    private static void add(List<Declaration> declarations, String property, String value) {
        if (!NetChar.isNullOrWhiteSpace(value)) {
            declarations.add(new Declaration(property, NetText.trim(value)));
        }
    }

    private static String keyword(String attribute) {
        return attribute == null ? "" : CssValues.lower(NetText.trim(attribute));
    }

    /** The presentational attributes of HTML 4, below the author's declarations. */
    private static void presentational(HtmlNode element, List<Declaration> declarations) {
        var name = element.name;
        var align = element.attribute("align");
        switch (name) {
            case "p", "div", "h1", "h2", "h3", "h4", "h5", "h6" -> add(declarations, "text-align", align);
            default -> {}
        }

        add(declarations, "background-color", element.attribute("bgcolor"));
        if (name.equals("table")) {
            var border = element.attribute("border");
            if (border != null && tableBorder(border) > 0) {
                add(declarations, "border", tableBorder(border) + "px outset gray");
            }

            add(declarations, "border-spacing", pixels(element.attribute("cellspacing")));
            if (keyword(align).equals("center")) {
                add(declarations, "margin-left", "auto");
                add(declarations, "margin-right", "auto");
            }
        }

        var column = name.equals("col") || name.equals("colgroup");
        var cell = name.equals("td") || name.equals("th");
        if (column || cell || name.equals("tr") || name.equals("thead") || name.equals("tbody") || name.equals("tfoot")) {
            if (!column) {
                add(declarations, "text-align", align);
            }

            add(declarations, "vertical-align", element.attribute("valign"));
        }

        if (cell && element.attribute("nowrap") != null) {
            add(declarations, "white-space", "nowrap");
        }

        if (column || cell || name.equals("img") || name.equals("hr") || name.equals("table") || name.equals("tr")) {
            if (!name.equals("tr")) {
                add(declarations, "width", pixels(element.attribute("width")));
            }

            if (!column) {
                add(declarations, "height", pixels(element.attribute("height")));
            }
        }

        if (name.equals("font")) {
            add(declarations, "color", element.attribute("color"));
            add(declarations, "font-family", element.attribute("face"));
            var text = element.attribute("size") == null ? "" : NetText.trim(element.attribute("size"));
            var size = CssValues.integer(text);
            if (size != null) {
                var level = text.startsWith("+") || text.startsWith("-") ? 3 + size : size;
                add(declarations, "font-size", switch (Math.clamp(level, 1, 7)) {
                    case 1 -> "x-small";
                    case 2 -> "small";
                    case 3 -> "medium";
                    case 4 -> "large";
                    case 5 -> "x-large";
                    case 6 -> "xx-large";
                    default -> "xxx-large";
                });
            }
        }

        var type = element.attribute("type");
        if (type != null && (name.equals("ol") || name.equals("ul") || name.equals("li"))) {
            add(declarations, "list-style-type", switch (type) {
                case "1" -> "decimal";
                case "a" -> "lower-alpha";
                case "A" -> "upper-alpha";
                case "i" -> "lower-roman";
                case "I" -> "upper-roman";
                default -> CssValues.lower(type);
            });
        }

        // align left or right makes a picture or table float; br clear moves below the floats.
        if ((name.equals("img") || name.equals("table")) && (keyword(align).equals("left") || keyword(align).equals("right"))) {
            add(declarations, "float", keyword(align));
        }

        if (name.equals("img")) {
            var horizontal = pixels(element.attribute("hspace"));
            add(declarations, "margin-left", horizontal);
            add(declarations, "margin-right", horizontal);
            var vertical = pixels(element.attribute("vspace"));
            add(declarations, "margin-top", vertical);
            add(declarations, "margin-bottom", vertical);
        }

        if (name.equals("br")) {
            var clear = keyword(element.attribute("clear"));
            add(declarations, "clear", clear.equals("all") ? "both" : clear);
        }

        if (name.equals("body")) {
            add(declarations, "color", element.attribute("text"));
        }
    }

    /** Applies one declaration; an invalid value is left out, as in a browser. */
    private static void apply(CssStyle style, CssStyle parent, String property, String value, double rootFontSize, Consumer<String> warn, boolean sizeOnly) {
        var text = NetText.trim(value);
        if (text.isEmpty()) {
            return;
        }

        var keyword = CssValues.lower(text);
        if (keyword.equals("inherit") || keyword.equals("initial") || keyword.equals("unset")) {
            copy(style, keyword.equals("inherit") || (keyword.equals("unset") && isInherited(property)) ? parent : INITIAL, property);
            return;
        }

        if (sizeOnly) {
            if (property.equals("font-size")) {
                fontSize(style, parent, keyword, rootFontSize);
            } else {
                font(style, parent, text, rootFontSize, true);
            }

            return;
        }

        Function<String, CssLength> lengths = word -> CssValues.length(word, style.fontSize, rootFontSize);
        switch (property) {
            case "display" -> display(style, keyword, warn);
            case "color" -> {
                var paint = CssValues.color(text);
                if (paint != null && paint.color() != null) {
                    style.color = paint.color();
                } else if (paint == null && keyword.equals("currentcolor")) {
                    style.color = parent.color;
                }
            }
            case "font-family" -> style.fontFamily = text;
            case "font-weight" -> fontWeight(style, parent, keyword);
            case "font-style" -> {
                if (keyword.equals("italic") || keyword.equals("oblique") || keyword.equals("normal")) {
                    style.italic = !keyword.equals("normal");
                }
            }
            case "font" -> font(style, parent, text, rootFontSize, false);
            case "line-height" -> lineHeight(style, keyword, rootFontSize);
            case "text-align" -> style.textAlign = switch (keyword) {
                case "right", "end", "-webkit-right" -> CssTextAlign.RIGHT;
                case "center", "-webkit-center" -> CssTextAlign.CENTER;
                case "justify" -> CssTextAlign.JUSTIFY;
                case "left", "start", "-webkit-left" -> CssTextAlign.LEFT;
                default -> style.textAlign;
            };
            case "text-indent" -> {
                var indent = lengths.apply(keyword);
                if (indent != null && !indent.isAuto() && !indent.isNone()) {
                    style.textIndent = indent;
                }
            }
            case "text-transform" -> {
                switch (keyword) {
                    case "none", "uppercase", "lowercase", "capitalize" -> style.textTransform = keyword;
                    default -> {}
                }
            }
            case "text-decoration", "text-decoration-line" -> decoration(style, parent, keyword);
            case "white-space" -> style.whiteSpace = switch (keyword) {
                case "pre" -> CssWhiteSpace.PRE;
                case "nowrap" -> CssWhiteSpace.NO_WRAP;
                case "pre-wrap", "break-spaces" -> CssWhiteSpace.PRE_WRAP;
                case "pre-line" -> CssWhiteSpace.PRE_LINE;
                case "normal" -> CssWhiteSpace.NORMAL;
                default -> style.whiteSpace;
            };
            case "letter-spacing" -> style.letterSpacing = spacing(lengths, keyword, style.letterSpacing);
            case "word-spacing" -> style.wordSpacing = spacing(lengths, keyword, style.wordSpacing);
            case "visibility" -> {
                if (keyword.equals("hidden") || keyword.equals("collapse") || keyword.equals("visible")) {
                    style.hidden = !keyword.equals("visible");
                }
            }
            case "list-style-type" -> listStyleType(style, keyword);
            case "list-style-position" -> style.listStyleInside = flag(keyword, "inside", "outside", style.listStyleInside);
            case "list-style" -> {
                for (var word : CssValues.words(keyword)) {
                    style.listStyleInside = flag(word, "inside", "outside", style.listStyleInside);
                    listStyleType(style, word);
                }
            }
            case "orphans", "widows" -> {
                var lines = HtmlStyles.digits(keyword);
                if (lines != null && lines >= 1) {
                    if (property.equals("orphans")) {
                        style.orphans = Math.min(lines, 100);
                    } else {
                        style.widows = Math.min(lines, 100);
                    }
                }
            }
            case "margin" -> sides(style.margin, keyword, lengths, true);
            case "padding" -> sides(style.padding, keyword, lengths, false);
            case "margin-top", "margin-right", "margin-bottom", "margin-left" -> {
                var margin = lengths.apply(keyword);
                if (margin != null && !margin.isNone()) {
                    style.margin[side(property)] = margin;
                }
            }
            case "padding-top", "padding-right", "padding-bottom", "padding-left" ->
                style.padding[side(property)] = size(lengths.apply(keyword), style.padding[side(property)], false);
            case "border" -> {
                for (var side = 0; side < 4; side++) {
                    style.border[side] = border(keyword, style.border[side], style.fontSize, rootFontSize);
                }
            }
            case "border-top", "border-right", "border-bottom", "border-left" ->
                style.border[side(property)] = border(keyword, style.border[side(property)], style.fontSize, rootFontSize);
            case "border-width", "border-style", "border-color" -> borderPart(style, property.substring(7), CssValues.words(text), rootFontSize, 0, 1, 2, 3);
            case "border-top-width", "border-right-width", "border-bottom-width", "border-left-width",
                "border-top-style", "border-right-style", "border-bottom-style", "border-left-style",
                "border-top-color", "border-right-color", "border-bottom-color", "border-left-color" ->
                borderPart(style, property.substring(property.lastIndexOf('-') + 1), List.of(text), rootFontSize, side(property));
            case "border-radius" -> {
                var words = CssValues.words(keyword);
                var radius = words.isEmpty() ? null : lengths.apply(words.get(0).split("/", -1)[0]);
                if (radius != null && radius.isPoints()) {
                    style.borderRadius = Math.max(0, radius.value());
                }
            }
            case "background-color" -> {
                var paint = CssValues.color(text);
                if (paint != null) {
                    style.background = paint.color();
                }
            }
            case "background" -> background(style, text, warn);
            case "background-image" -> {
                if (!keyword.equals("none")) {
                    warn.accept("HTML to PDF: background images are not drawn.");
                }
            }
            case "width" -> style.width = size(lengths.apply(keyword), style.width, true);
            case "height" -> style.height = size(lengths.apply(keyword), style.height, true);
            case "min-width" -> style.minWidth = size(lengths.apply(keyword), style.minWidth, true);
            case "min-height" -> style.minHeight = size(lengths.apply(keyword), style.minHeight, true);
            case "max-width" -> style.maxWidth = keyword.equals("none") ? CssLength.NONE : size(lengths.apply(keyword), style.maxWidth, false);
            case "max-height" -> style.maxHeight = keyword.equals("none") ? CssLength.NONE : size(lengths.apply(keyword), style.maxHeight, false);
            case "box-sizing" -> style.borderBox = flag(keyword, "border-box", "content-box", style.borderBox);
            case "vertical-align" -> {
                var length = lengths.apply(keyword);
                if (switch (keyword) {
                    case "baseline", "sub", "super", "top", "text-top", "middle", "bottom", "text-bottom" -> true;
                    default -> length != null && !length.isAuto() && !length.isNone();
                }) {
                    verticalAlign(style, parent, keyword, rootFontSize);
                    style.verticalAlign = keyword;
                }
            }
            case "border-collapse" -> style.borderCollapse = flag(keyword, "collapse", "separate", style.borderCollapse);
            case "border-spacing" -> {
                var spacings = CssValues.words(keyword).stream().map(lengths).toList();
                if ((spacings.size() == 1 || spacings.size() == 2) && spacings.stream().allMatch(length -> length != null && length.isPoints() && length.value() >= 0)) {
                    style.borderSpacingX = spacings.get(0).value();
                    style.borderSpacingY = spacings.get(spacings.size() - 1).value();
                }
            }
            case "empty-cells" -> style.emptyCellsHidden = flag(keyword, "hide", "show", style.emptyCellsHidden);
            case "caption-side" -> style.captionBottom = flag(keyword, "bottom", "top", style.captionBottom);
            case "table-layout" -> style.fixedTableLayout = flag(keyword, "fixed", "auto", style.fixedTableLayout);
            case "page-break-before", "break-before" -> style.breakBefore = breaks(keyword, style.breakBefore);
            case "page-break-after", "break-after" -> style.breakAfter = breaks(keyword, style.breakAfter);
            case "page-break-inside", "break-inside" -> style.avoidBreakInside = keyword.equals("avoid-page") || flag(keyword, "avoid", "auto", style.avoidBreakInside);
            case "float" -> style.floating = switch (keyword) {
                case "none", "left", "right" -> keyword;
                case "inline-start" -> "left";
                case "inline-end" -> "right";
                default -> style.floating;
            };
            case "clear" -> {
                switch (keyword) {
                    case "none", "left", "right", "both" -> style.clear = keyword;
                    default -> {}
                }
            }
            case "overflow", "overflow-x", "overflow-y" -> {
                switch (keyword) {
                    case "visible", "hidden", "clip", "scroll", "auto" ->
                        style.overflow = keyword.equals("visible") && !property.equals("overflow") ? style.overflow : keyword;
                    default -> {}
                }
            }
            case "flex-direction", "flex-wrap", "flex-flow" -> {
                var flow = CssValues.words(keyword);
                if (!flow.stream().allMatch(word -> switch (word) {
                    case "row", "row-reverse", "column", "column-reverse", "nowrap", "wrap", "wrap-reverse" -> true;
                    default -> false;
                })) {
                    return;
                }

                for (var word : flow) {
                    switch (word) {
                        case "row", "row-reverse", "column", "column-reverse" -> style.flexDirection = property.equals("flex-wrap") ? style.flexDirection : word;
                        case "nowrap", "wrap", "wrap-reverse" -> style.flexWrap = property.equals("flex-direction") ? style.flexWrap : word;
                        default -> {}
                    }
                }
            }
            case "justify-content" -> style.justifyContent = switch (keyword) {
                case "normal", "stretch" -> "normal";
                // start, end, left and right are physical: the layout turns them for a reversed direction.
                case "flex-start", "flex-end", "start", "end", "left", "right", "center", "space-between", "space-around", "space-evenly" -> keyword;
                default -> style.justifyContent;
            };
            case "align-items" -> style.alignItems = Objects.requireNonNullElse(alignment(keyword), style.alignItems);
            case "align-content" -> style.alignContent = switch (keyword) {
                case "normal", "stretch" -> "stretch";
                case "baseline", "first baseline" -> "start";
                case "last baseline" -> "end";
                // start and end do not turn with wrap-reverse, flex-start and flex-end do: the layout tells them apart.
                case "flex-start", "flex-end", "start", "end", "center", "space-between", "space-around", "space-evenly" -> keyword;
                default -> style.alignContent;
            };
            case "align-self" -> style.alignSelf = keyword.equals("auto") ? "auto" : Objects.requireNonNullElse(alignment(keyword), style.alignSelf);
            case "justify-items" -> style.justifyItems = Objects.requireNonNullElse(justification(keyword), style.justifyItems);
            case "justify-self" -> style.justifySelf = keyword.equals("auto") ? "auto" : Objects.requireNonNullElse(justification(keyword), style.justifySelf);
            case "place-content", "place-items", "place-self" -> {
                // <align> <justify>?, the first for both when it stands alone.
                var places = CssValues.words(keyword);
                if (places.size() == 1 || places.size() == 2) {
                    apply(style, parent, "align" + property.substring(5), places.get(0), rootFontSize, warn, sizeOnly);
                    apply(style, parent, "justify" + property.substring(5), places.get(places.size() - 1), rootFontSize, warn, sizeOnly);
                }
            }
            case "flex-grow", "flex-shrink" -> {
                var factor = factor(keyword);
                if (factor != null) {
                    if (property.equals("flex-grow")) {
                        style.flexGrow = factor;
                    } else {
                        style.flexShrink = factor;
                    }
                }
            }
            case "flex-basis" -> {
                style.flexBasisContent = keyword.equals("content");
                style.flexBasis = style.flexBasisContent ? CssLength.AUTO : size(lengths.apply(keyword), style.flexBasis, true);
            }
            case "flex" -> flex(style, keyword, lengths);
            case "order" -> {
                var order = CssValues.integer(keyword);
                if (order != null) {
                    style.order = order;
                }
            }
            case "gap", "row-gap", "column-gap", "grid-gap", "grid-row-gap", "grid-column-gap" -> {
                var gaps = CssValues.words(keyword).stream().map(word -> word.equals("normal") ? CssLength.ZERO : size(lengths.apply(word), CssLength.NONE, false)).toList();
                if ((gaps.size() == 1 || gaps.size() == 2) && gaps.stream().noneMatch(CssLength::isNone)) {
                    if (!property.endsWith("column-gap")) {
                        style.rowGap = gaps.get(0);
                    }

                    if (!property.endsWith("row-gap")) {
                        style.columnGap = gaps.get(gaps.size() - 1);
                    }
                }
            }
            case "position" -> {
                switch (keyword) {
                    case "static", "relative", "absolute", "fixed", "sticky" -> style.position = keyword;
                    default -> {}
                }
            }
            case "top", "right", "bottom", "left" -> {
                var inset = lengths.apply(keyword);
                if (inset != null && !inset.isNone()) {
                    style.inset[side("-" + property)] = inset;
                }
            }
            case "string-set" -> style.stringSet = keyword.equals("none") ? null : text;
            case "page" -> {
                if (keyword.equals("auto")) {
                    style.page = null;
                } else if (CssPage.isName(keyword)) {
                    style.page = keyword;
                }
            }
            case "z-index" -> {
                var level = CssValues.integer(keyword);
                if (keyword.equals("auto")) {
                    style.zIndex = null;
                } else if (level != null) {
                    style.zIndex = Math.clamp(level, -1_000_000, 1_000_000);
                }
            }
            default -> {
                if (property.startsWith("grid") && !property.endsWith("gap")) {
                    CssGridProperties.apply(style, property, keyword, lengths, warn);
                }
            }
        }
    }

    /** Whether a keyword is {@code on} or {@code off}; another one leaves the value as it is. */
    private static boolean flag(String keyword, String on, String off, boolean current) {
        return keyword.equals(on) || (!keyword.equals(off) && current);
    }

    private static double spacing(Function<String, CssLength> lengths, String keyword, double current) {
        if (keyword.equals("normal")) {
            return 0;
        }

        var length = lengths.apply(keyword);
        return length != null && length.isPoints() ? length.value() : current;
    }

    static boolean isInherited(String property) {
        return property.startsWith("font") || property.startsWith("list-style") || switch (property) {
            case "color", "line-height", "text-align", "text-indent", "text-transform", "white-space", "letter-spacing", "word-spacing", "visibility", "orphans",
                "widows", "border-collapse", "border-spacing", "empty-cells", "caption-side" -> true;
            default -> false;
        };
    }

    /** The property of {@code source} taken over, for {@code inherit}, {@code initial} and {@code unset}. */
    private static void copy(CssStyle style, CssStyle source, String property) {
        switch (property) {
            case "color" -> style.color = source.color;
            case "font-size" -> style.fontSize = source.fontSize;
            case "font-family" -> style.fontFamily = source.fontFamily;
            case "font-weight" -> style.fontWeight = source.fontWeight;
            case "font-style" -> style.italic = source.italic;
            case "line-height" -> {
                style.lineHeightFactor = source.lineHeightFactor;
                style.lineHeightPoints = source.lineHeightPoints;
            }
            case "text-align" -> style.textAlign = source.textAlign;
            case "text-indent" -> style.textIndent = source.textIndent;
            case "white-space" -> style.whiteSpace = source.whiteSpace;
            case "background-color", "background" -> style.background = source.background;
            case "width" -> style.width = source.width;
            case "height" -> style.height = source.height;
            case "margin" -> style.margin = source.margin.clone();
            case "padding" -> style.padding = source.padding.clone();
            case "border" -> style.border = source.border.clone();
            case "margin-top", "margin-right", "margin-bottom", "margin-left" -> style.margin[side(property)] = source.margin[side(property)];
            case "padding-top", "padding-right", "padding-bottom", "padding-left" -> style.padding[side(property)] = source.padding[side(property)];
            case "list-style-type" -> style.listStyleType = source.listStyleType;
            case "display" -> {
                style.display = source.display;
                style.flowRoot = source.flowRoot;
                style.inlineTable = source.inlineTable;
                style.flexContainer = source.flexContainer;
                style.gridContainer = source.gridContainer;
            }
            case "float" -> style.floating = source.floating;
            case "position" -> style.position = source.position;
            case "top", "right", "bottom", "left" -> style.inset[side(property)] = source.inset[side(property)];
            case "z-index" -> style.zIndex = source.zIndex;
            case "clear" -> style.clear = source.clear;
            case "page" -> style.page = source.page;
            case "string-set" -> style.stringSet = source.stringSet;
            case "overflow", "overflow-x", "overflow-y" -> style.overflow = source.overflow;
            case "visibility" -> style.hidden = source.hidden;
            case "text-transform" -> style.textTransform = source.textTransform;
            case "vertical-align" -> {
                style.verticalAlign = source.verticalAlign;
                style.baselineShift = source.baselineShift;
            }
            case "border-collapse" -> style.borderCollapse = source.borderCollapse;
            case "border-spacing" -> {
                style.borderSpacingX = source.borderSpacingX;
                style.borderSpacingY = source.borderSpacingY;
            }
            case "empty-cells" -> style.emptyCellsHidden = source.emptyCellsHidden;
            case "caption-side" -> style.captionBottom = source.captionBottom;
            case "table-layout" -> style.fixedTableLayout = source.fixedTableLayout;
            case "min-width" -> style.minWidth = source.minWidth;
            case "min-height" -> style.minHeight = source.minHeight;
            case "flex-direction" -> style.flexDirection = source.flexDirection;
            case "flex-wrap" -> style.flexWrap = source.flexWrap;
            case "flex-flow" -> {
                style.flexDirection = source.flexDirection;
                style.flexWrap = source.flexWrap;
            }
            case "justify-content" -> style.justifyContent = source.justifyContent;
            case "align-items" -> style.alignItems = source.alignItems;
            case "align-content" -> style.alignContent = source.alignContent;
            case "align-self" -> style.alignSelf = source.alignSelf;
            case "flex-grow" -> style.flexGrow = source.flexGrow;
            case "flex-shrink" -> style.flexShrink = source.flexShrink;
            case "flex-basis" -> {
                style.flexBasis = source.flexBasis;
                style.flexBasisContent = source.flexBasisContent;
            }
            case "flex" -> {
                style.flexGrow = source.flexGrow;
                style.flexShrink = source.flexShrink;
                style.flexBasis = source.flexBasis;
                style.flexBasisContent = source.flexBasisContent;
            }
            case "order" -> style.order = source.order;
            case "gap" -> {
                style.rowGap = source.rowGap;
                style.columnGap = source.columnGap;
            }
            case "row-gap" -> style.rowGap = source.rowGap;
            case "column-gap" -> style.columnGap = source.columnGap;
            case "justify-items" -> style.justifyItems = source.justifyItems;
            case "justify-self" -> style.justifySelf = source.justifySelf;
            default -> {
                if (property.startsWith("grid")) {
                    CssGridProperties.copy(style, source, property);
                }
            }
        }
    }

    static int side(String property) {
        return property.contains("-top") ? 0 : property.contains("-right") ? 1 : property.contains("-bottom") ? 2 : 3;
    }

    private static void display(CssStyle style, String keyword, Consumer<String> warn) {
        var display = switch (keyword) {
            case "none" -> CssDisplay.NONE;
            case "block", "flow-root", "flex", "grid" -> CssDisplay.BLOCK;
            case "inline", "contents" -> CssDisplay.INLINE;
            case "list-item" -> CssDisplay.LIST_ITEM;
            case "table", "inline-table" -> CssDisplay.TABLE;
            case "table-row-group" -> CssDisplay.TABLE_ROW_GROUP;
            case "table-header-group" -> CssDisplay.TABLE_HEADER_GROUP;
            case "table-footer-group" -> CssDisplay.TABLE_FOOTER_GROUP;
            case "table-row" -> CssDisplay.TABLE_ROW;
            case "table-cell" -> CssDisplay.TABLE_CELL;
            case "table-caption" -> CssDisplay.TABLE_CAPTION;
            case "table-column" -> CssDisplay.TABLE_COLUMN;
            case "table-column-group" -> CssDisplay.TABLE_COLUMN_GROUP;
            case "inline-block", "inline-flex", "inline-grid" -> CssDisplay.INLINE_BLOCK;
            default -> null;
        };
        if (display == null) {
            warn.accept("HTML to PDF: display '" + keyword + "' is not known; the box keeps its display.");
            return;
        }

        style.display = display;
        style.flowRoot = keyword.equals("flow-root");
        style.inlineTable = keyword.equals("inline-table");
        style.flexContainer = keyword.equals("flex") || keyword.equals("inline-flex");
        style.gridContainer = keyword.equals("grid") || keyword.equals("inline-grid");
    }

    private static void fontSize(CssStyle style, CssStyle parent, String keyword, double rootFontSize) {
        var size = fontSize(parent, keyword, rootFontSize);
        if (!Double.isNaN(size)) {
            style.fontSize = Math.clamp(size, 0.1, 10_000);
        }
    }

    /** A font size in points, NaN for a value that is none. */
    private static double fontSize(CssStyle parent, String keyword, double rootFontSize) {
        return switch (keyword) {
            case "xx-small" -> 9 * CssValues.PIXEL;
            case "x-small" -> 10 * CssValues.PIXEL;
            case "small" -> 13 * CssValues.PIXEL;
            case "medium" -> 16 * CssValues.PIXEL;
            case "large" -> 18 * CssValues.PIXEL;
            case "x-large" -> 24 * CssValues.PIXEL;
            case "xx-large" -> 32 * CssValues.PIXEL;
            case "xxx-large" -> 48 * CssValues.PIXEL;
            case "smaller" -> parent.fontSize / 1.2;
            case "larger" -> parent.fontSize * 1.2;
            default -> {
                var length = CssValues.length(keyword, parent.fontSize, rootFontSize);
                yield length == null || length.isAuto() || length.isNone() || !(length.value() >= 0) ? Double.NaN
                    : length.isPoints() ? length.value() : length.value() * parent.fontSize / 100;
            }
        };
    }

    private static void fontWeight(CssStyle style, CssStyle parent, String keyword) {
        var number = CssValues.number(keyword);
        style.fontWeight = switch (keyword) {
            case "normal" -> 400;
            case "bold" -> 700;
            case "bolder" -> parent.fontWeight < 350 ? 400 : parent.fontWeight < 550 ? 700 : 900;
            case "lighter" -> parent.fontWeight < 550 ? 100 : parent.fontWeight < 750 ? 400 : 700;
            default -> number != null && number >= 1 && number <= 1000 ? (int) (double) number : style.fontWeight;
        };
    }

    private static boolean isFontSize(String word) {
        var size = CssValues.lower(word.split("/", -1)[0]);

        // A plain number before the size is a weight (font: 700 14px Arial).
        if (size.isEmpty() || (CssValues.number(size) != null && !size.equals("0"))) {
            return false;
        }

        var first = size.charAt(0);
        return (first >= '0' && first <= '9') || first == '.' || size.endsWith("small") || size.endsWith("large")
            || size.equals("medium") || size.equals("smaller") || size.equals("larger");
    }

    /** The {@code font} shorthand: style, variant and weight, then size with an optional line height, then the family. */
    private static void font(CssStyle style, CssStyle parent, String value, double rootFontSize, boolean sizeOnly) {
        var words = CssValues.words(value);
        var at = 0;
        while (at < words.size() && !isFontSize(words.get(at))) {
            at++;
        }

        if (at >= words.size() - 1) {
            return;
        }

        var parts = words.get(at).split("/", 2);
        if (Double.isNaN(fontSize(parent, CssValues.lower(parts[0]), rootFontSize)) || !words.subList(0, at).stream().allMatch(before -> {
            var word = CssValues.lower(before);
            return CssValues.number(word) != null || word.endsWith("condensed") || word.endsWith("expanded") || switch (word) {
                case "normal", "italic", "oblique", "small-caps", "bold", "bolder", "lighter" -> true;
                default -> false;
            };
        })) {
            return;
        }

        if (sizeOnly) {
            fontSize(style, parent, CssValues.lower(parts[0]), rootFontSize);
            return;
        }

        style.italic = false;
        style.fontWeight = 400;
        style.lineHeightFactor = Double.NaN;
        style.lineHeightPoints = null;
        for (var before : words.subList(0, at)) {
            var word = CssValues.lower(before);
            if (word.equals("italic") || word.equals("oblique")) {
                style.italic = true;
            } else if (word.equals("bold") || word.equals("bolder") || word.equals("lighter") || CssValues.number(word) != null) {
                fontWeight(style, parent, word);
            }
        }

        if (parts.length == 2) {
            lineHeight(style, CssValues.lower(parts[1]), rootFontSize);
        }

        style.fontFamily = String.join(" ", words.subList(at + 1, words.size()));
    }

    private static void lineHeight(CssStyle style, String keyword, double rootFontSize) {
        var factor = CssValues.number(keyword);
        if (keyword.equals("normal") || (factor != null && factor >= 0)) {
            style.lineHeightFactor = factor == null ? Double.NaN : Math.min(factor, 100);
            style.lineHeightPoints = null;
            return;
        }

        var length = CssValues.length(keyword, style.fontSize, rootFontSize);
        if (length != null && length.value() >= 0 && (length.isPoints() || length.isPercent())) {
            style.lineHeightPoints = length.isPoints() ? length.value() : length.value() * style.fontSize / 100;
        }
    }

    private static void decoration(CssStyle style, CssStyle parent, String keyword) {
        var own = 0;
        for (var word : CssValues.words(keyword)) {
            own |= switch (word) {
                case "underline" -> CssStyle.UNDERLINE;
                case "overline" -> CssStyle.OVERLINE;
                case "line-through" -> CssStyle.LINE_THROUGH;
                default -> 0;
            };
            switch (word) {
                case "underline", "overline", "line-through", "none", "blink", "solid", "double", "dotted", "dashed", "wavy", "auto", "from-font" -> {}
                default -> {
                    if (word.indexOf('(') < 0 && CssValues.color(word) == null && CssValues.length(word, style.fontSize, style.fontSize) == null) {
                        return;
                    }
                }
            }
        }

        // Decorations propagate to the descendants; none on a child does not take away its parent's.
        style.decorations = parent.decorations | own;
    }

    private static void listStyleType(CssStyle style, String keyword) {
        if (LIST_STYLES.contains(keyword)) {
            style.listStyleType = keyword;
        }
    }

    /** The index of the value for a side among one to four values: top, right, bottom, left. */
    static int valueOf(int side, int count) {
        return switch (count) {
            case 1 -> 0;
            case 2 -> side % 2;
            case 3 -> side == 3 ? 1 : side;
            default -> side;
        };
    }

    private static void sides(CssLength[] sides, String value, Function<String, CssLength> lengths, boolean allowAuto) {
        var values = CssValues.words(value).stream().map(lengths).toList();
        if (values.isEmpty() || values.size() > 4
            || values.stream().anyMatch(item -> item == null || item.isNone() || (!allowAuto && (item.isAuto() || item.value() < 0)))) {
            return;
        }

        for (var side = 0; side < 4; side++) {
            sides[side] = values.get(valueOf(side, values.size()));
        }
    }

    /**
     * A border shorthand, or {@code before} when a word of it is not valid. A function that is not known (a colour of
     * {@code var()}) only leaves a border that is drawn; without one the rest of the shorthand counts.
     */
    private static CssBorder border(String value, CssBorder before, double fontSize, double rootFontSize) {
        var border = CssBorder.NONE.withWidth(3 * CssValues.PIXEL);
        boolean styled = false, sized = false, coloured = false;
        for (var word : CssValues.words(value)) {
            // Each part stands at most once.
            var current = CssValues.lower(word).equals("currentcolor");
            var style = styled ? null : borderStyle(word);
            var width = style != null || sized ? null : borderWidth(word, fontSize, rootFontSize);
            var paint = style != null || width != null || coloured ? null : current ? new CssPaint(null) : CssValues.color(word);
            if (style != null) {
                border = border.withStyle(style);
                styled = true;
            } else if (width != null) {
                border = border.withWidth(width);
                sized = true;
            } else if (paint != null) {
                border = current ? new CssBorder(border.width(), border.style(), null, false) : border.withPaint(paint);
                coloured = true;
            } else if (word.indexOf('(') < 0 || before.style() != CssBorder.Style.NONE) {
                return before;
            }
        }

        return border;
    }

    private static void borderPart(CssStyle style, String part, List<String> words, double rootFontSize, int... sides) {
        if (words.isEmpty() || words.size() > 4) {
            return;
        }

        // One wrong word makes the whole declaration invalid.
        if (!words.stream().allMatch(word -> switch (part) {
            case "width" -> borderWidth(word, style.fontSize, rootFontSize) != null;
            case "style" -> borderStyle(word) != null;
            default -> CssValues.color(word) != null || CssValues.lower(word).equals("currentcolor");
        })) {
            return;
        }

        for (var side : sides) {
            var word = CssValues.lower(words.get(valueOf(side, words.size())));
            var border = style.border[side];
            var width = part.equals("width") ? borderWidth(word, style.fontSize, rootFontSize) : null;
            var borderStyle = part.equals("style") ? borderStyle(word) : null;
            var paint = part.equals("color") ? CssValues.color(word) : null;
            style.border[side] = width != null ? border.withWidth(width) : borderStyle != null ? border.withStyle(borderStyle) : paint != null ? border.withPaint(paint)
                : part.equals("color") ? new CssBorder(border.width(), border.style(), null, false) : border;
        }
    }

    private static CssBorder.Style borderStyle(String word) {
        return switch (CssValues.lower(word)) {
            case "none" -> CssBorder.Style.NONE;
            case "hidden" -> CssBorder.Style.HIDDEN;
            case "solid", "groove", "ridge", "inset", "outset" -> CssBorder.Style.SOLID;
            case "dashed" -> CssBorder.Style.DASHED;
            case "dotted" -> CssBorder.Style.DOTTED;
            case "double" -> CssBorder.Style.DOUBLE;
            default -> null;
        };
    }

    private static Double borderWidth(String word, double fontSize, double rootFontSize) {
        return switch (CssValues.lower(word)) {
            case "thin" -> 1 * CssValues.PIXEL;
            case "medium" -> 3 * CssValues.PIXEL;
            case "thick" -> 5 * CssValues.PIXEL;
            default -> {
                var length = CssValues.length(word, fontSize, rootFontSize);
                yield length != null && length.isPoints() && length.value() >= 0 ? (Double) length.value() : null;
            }
        };
    }

    /**
     * The colour of a background shorthand, none when it gives none. A gradient or another function that is not drawn leaves the
     * colour before it, which authors write for that case, as does a word that is not valid.
     */
    private static void background(CssStyle style, String value, Consumer<String> warn) {
        Color background = null;
        boolean given = false, skipped = false;
        for (var raw : CssValues.words(value.replace(",", ", "))) {
            var word = NetText.trim(raw, ',');
            var lower = CssValues.lower(word);
            var gradient = lower.contains("gradient(");
            var paint = given ? null : CssValues.color(word);
            if (gradient || lower.startsWith("url(")) {
                warn.accept("HTML to PDF: background images are not drawn.");
                skipped |= gradient;
            } else if (paint != null) {
                background = paint.color();
                given = true;
            } else if (word.indexOf('(') >= 0) {
                skipped = true;
            } else if (!Arrays.stream(word.split("/", -1)).allMatch(part -> part.isEmpty() || BACKGROUND_WORDS.contains(CssValues.lower(part))
                || CssValues.length(part, style.fontSize, style.fontSize) != null)) {
                return;
            }
        }

        if (given || !skipped) {
            style.background = background;
        }
    }

    private static final Set<String> BACKGROUND_WORDS = Set.of(
        "none", "left", "right", "top", "bottom", "center", "repeat", "repeat-x", "repeat-y", "no-repeat", "space", "round", "fixed", "local",
        "scroll", "border-box", "padding-box", "content-box", "text", "cover", "contain", "auto", "currentcolor");

    /** A box alignment keyword of {@code align-items} or {@code align-self} as the layout knows it; null for an unknown one. */
    private static String alignment(String keyword) {
        return switch (keyword) {
            case "stretch", "normal" -> "stretch";
            case "flex-start", "flex-end", "center" -> keyword;
            // start and end are the container's own sides: they do not turn with wrap-reverse (the layout tells them apart).
            case "start", "self-start" -> "start";
            case "end", "self-end" -> "end";
            case "baseline", "first baseline", "last baseline" -> "baseline";
            default -> null;
        };
    }

    /** A keyword of {@code justify-items} or {@code justify-self}: those of {@link #alignment}, left and right. */
    private static String justification(String keyword) {
        return alignment(keyword.equals("left") ? "start" : keyword.equals("right") ? "end" : keyword);
    }

    /** A flex factor: a number not below 0, cut at 10^6 so a hostile factor gives a big box, not an overflow. */
    private static Double factor(String word) {
        var value = CssValues.number(word);
        return value != null && value >= 0 ? (Double) Math.min(value, 1_000_000) : null;
    }

    private static void flex(CssStyle style, double grow, double shrink, CssLength basis, boolean content) {
        style.flexGrow = grow;
        style.flexShrink = shrink;
        style.flexBasis = basis;
        style.flexBasisContent = content;
    }

    /** The {@code flex} shorthand: none, auto, or up to two factors and a basis (a lone factor sets the basis to 0). */
    private static void flex(CssStyle style, String keyword, Function<String, CssLength> lengths) {
        if (keyword.equals("none") || keyword.equals("auto")) {
            var factor = keyword.equals("auto") ? 1 : 0;
            flex(style, factor, factor, CssLength.AUTO, false);
            return;
        }

        var factors = new ArrayList<Double>();
        CssLength basis = null;
        var content = false;
        var afterFactor = false;
        for (var word : CssValues.words(keyword)) {
            // <grow> <shrink>? || <basis>: the factors stand together, the basis before or after them.
            var factor = factor(word);
            if (factor != null && (factors.isEmpty() || (factors.size() == 1 && afterFactor))) {
                factors.add(factor);
                afterFactor = true;
                continue;
            }

            afterFactor = false;
            if (basis != null || content) {
                return;
            }

            var given = lengths.apply(word);
            if (word.equals("content")) {
                content = true;
            } else if (given != null && !given.isNone() && (given.isAuto() || given.value() >= 0)) {
                basis = given;
            } else {
                return;
            }
        }

        if (factors.isEmpty() && basis == null && !content) {
            return;
        }

        flex(style, factors.isEmpty() ? 1 : factors.get(0), factors.size() > 1 ? factors.get(1) : 1,
            basis != null ? basis : !factors.isEmpty() && !content ? CssLength.ZERO : CssLength.AUTO, content);
    }

    private static CssLength size(CssLength length, CssLength current, boolean allowAuto) {
        return length != null && !length.isNone() && (allowAuto || !length.isAuto()) && length.value() >= 0 ? length : current;
    }

    private static void verticalAlign(CssStyle style, CssStyle parent, String keyword, double rootFontSize) {
        var length = CssValues.length(keyword, style.fontSize, rootFontSize);
        style.baselineShift = switch (keyword) {
            case "sub" -> -parent.fontSize / 5;
            case "super" -> parent.fontSize / 3;
            // shortcut: top, middle, bottom, text-top and text-bottom stay on the baseline.
            default -> length == null ? 0 : length.isPoints() ? length.value() : length.isPercent() ? length.value() * style.lineHeight(1.15) / 100 : 0;
        };
    }

    private static CssBreak breaks(String keyword, CssBreak current) {
        return switch (keyword) {
            case "always", "page", "left", "right", "recto", "verso" -> CssBreak.PAGE;
            case "avoid", "avoid-page" -> CssBreak.AVOID;
            case "auto" -> CssBreak.AUTO;
            default -> current;
        };
    }
}
