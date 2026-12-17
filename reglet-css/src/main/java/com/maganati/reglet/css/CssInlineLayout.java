package com.maganati.reglet.css;

import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.pdf.internal.FontMeasure;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;
import java.util.regex.Pattern;

/** Breaks the inline content of a block into lines (CSS 2.1, 9.4.2, 10.8, 16). */
final class CssInlineLayout {
    private static final double BULLET_SIZE = 0.35;
    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    private final CssFonts fonts;
    private final CssLayout layout;

    CssInlineLayout(CssFonts fonts, CssLayout layout) {
        this.fonts = fonts;
        this.layout = layout;
    }

    /** Where the next line of atoms starts. */
    static final class Position {
        int index;
    }

    /** The part of a line above and below the baseline. */
    record Extent(double top, double bottom) {}

    /** Whether the content holds a float, which needs the lines broken one by one beside it. */
    static boolean hasFloats(CssBlock block) {
        return block.inlines.stream().anyMatch(inline -> inline instanceof CssInline.Floating || inline instanceof CssInline.OutOfFlow);
    }

    /** The atoms of a block's inline content, for {@link #next}; an inside marker opens them. */
    List<CssAtom> prepare(CssBlock block, double width, CssMarker insideMarker) {
        return atoms(block.inlines, width, insideMarker, false);
    }

    /** The lines of a block of width {@code width}; an inside marker opens the first line. */
    List<CssLine> lines(CssBlock block, double width, CssMarker insideMarker) {
        var atoms = prepare(block, width, insideMarker);
        var indent = block.style.textIndent.resolve(width);
        var lines = new ArrayList<CssLine>();
        var position = new Position();
        while (true) {
            // The first line is narrower by the indent.
            var line = next(atoms, position, lines.isEmpty() ? width - indent : width);
            if (line == null) {
                break;
            }

            if (!line.forced && !line.hasContent && !lines.isEmpty()) {
                // Anchors after the last content stand on the last line.
                lines.get(lines.size() - 1).atoms.addAll(line.atoms);
                continue;
            }

            lines.add(line);
            if ((lines.size() & 255) == 0) {
                Cancellation.check();
            }
        }

        // A block whose content collapsed to nothing has no line box (only anchors keep one to stand at).
        if (lines.size() == 1 && !lines.get(0).forced && lines.get(0).atoms.stream().allMatch(item -> item.kind == CssAtom.Kind.ANCHOR)) {
            return lines.get(0).atoms.isEmpty() ? List.of() : lines;
        }

        for (var i = 0; i < lines.size(); i++) {
            place(lines.get(i), block.style, width, i == 0, i == lines.size() - 1);
        }

        return lines;
    }

    /**
     * The next line from the position on, at most {@code limit} wide: up to the last break opportunity before an atom that does
     * not fit, or a forced break. Null when nothing is left. Floats met on the way go to the line's floats; the caller places
     * those that come before any content first.
     */
    CssLine next(List<CssAtom> atoms, Position position, double limit) {
        var line = new CssLine();
        var sources = new ArrayList<Integer>();
        var floatSources = new ArrayList<Integer>();
        var lastBreak = -1;
        var lineWidth = 0.0;
        while (position.index < atoms.size()) {
            var atom = atoms.get(position.index);
            if (atom.kind == CssAtom.Kind.BREAK) {
                line.forced = true;
                line.clear = atom.style == null ? "none" : atom.style.clear;
                position.index++;
                return line;
            }

            if (atom.outside()) {
                line.floats.add(atom);
                floatSources.add(position.index++);
                continue;
            }

            if (atom.kind == CssAtom.Kind.SPACE && atom.collapsible && !line.hasContent) {
                position.index++;
                continue;
            }

            if ((atom.kind == CssAtom.Kind.WORD || atom.replaced()) && lastBreak >= 0 && lineWidth + atom.width > limit + 1e-6) {
                // The atoms after the last break opportunity go to the next line, with the floats met among them.
                var from = lastBreak + 1 < line.atoms.size() ? sources.get(lastBreak + 1) : position.index;
                line.atoms.subList(lastBreak + 1, line.atoms.size()).clear();
                for (var i = floatSources.size() - 1; i >= 0 && floatSources.get(i) >= from; i--) {
                    line.floats.remove(i);
                }

                position.index = from;
                return line;
            }

            if (atom.replaced() && atom.style.wraps() && !line.atoms.isEmpty() && line.atoms.get(line.atoms.size() - 1).kind != CssAtom.Kind.SPACE) {
                lastBreak = line.atoms.size() - 1;
            }

            line.atoms.add(atom);
            sources.add(position.index);
            lineWidth += atom.width;
            line.hasContent |= atom.kind != CssAtom.Kind.ANCHOR;
            if (atom.breakAfter) {
                lastBreak = line.atoms.size() - 1;
            }

            position.index++;
        }

        return line.atoms.isEmpty() && line.floats.isEmpty() ? null : line;
    }

    /** A line's height from its atoms and the block's strut, and its alignment in a width. */
    void place(CssLine line, CssStyle style, double width, boolean first, boolean last) {
        var strut = strut(style);
        line.top = strut.top;
        line.bottom = strut.bottom;
        for (var atom : line.atoms) {
            if (atom.kind != CssAtom.Kind.ANCHOR) {
                line.top = Math.max(line.top, atom.top);
                line.bottom = Math.max(line.bottom, atom.bottom);
            }
        }

        align(line, style, width, first, last);
    }

    /** The min-content and max-content widths of inline content (CSS 2.1, 17.5.2.2). */
    CssWidths intrinsic(CssBlock block) {
        var min = 0.0;
        var max = 0.0;
        var piece = 0.0;
        var line = block.style.textIndent.isPoints() ? block.style.textIndent.value() : 0;
        var hanging = 0.0;
        for (var atom : atoms(block.inlines, 0, null, true)) {
            switch (atom.kind) {
                case FLOAT -> {
                    // A float takes its width beside the line, and needs at least its narrowest width.
                    min = Math.max(min, atom.minWidth);
                    line += atom.width;
                }
                case OUT_OF_FLOW, ANCHOR -> {}
                case BREAK -> {
                    min = Math.max(min, piece);
                    max = Math.max(max, line - hanging);
                    piece = 0;
                    line = 0;
                    hanging = 0;
                }
                default -> {
                    if (atom.replaced() && atom.style.wraps() && piece > 0) {
                        min = Math.max(min, piece);
                        piece = 0;
                    }

                    line += atom.width;
                    if (atom.kind == CssAtom.Kind.INLINE_BLOCK) {
                        // Its narrowest width is the piece; it fills the line with its widest.
                        hanging = 0;
                        piece += atom.minWidth;
                        continue;
                    }

                    hanging = hangs(atom) ? hanging + atom.width : 0;
                    if (atom.breakAfter) {
                        min = Math.max(min, piece);
                        piece = 0;
                    } else {
                        piece += atom.width;
                    }
                }
            }
        }

        return new CssWidths(Math.max(min, piece), Math.max(max, line - hanging));
    }

    private static boolean hangs(CssAtom atom) {
        return atom.kind == CssAtom.Kind.SPACE && (atom.collapsible || atom.style.wraps());
    }

    /** The width of a line without its hanging spaces at the end. */
    private static double contentWidth(List<CssAtom> atoms) {
        var end = atoms.size();
        while (end > 0 && hangs(atoms.get(end - 1))) {
            end--;
        }

        var width = 0.0;
        for (var i = 0; i < end; i++) {
            width += atoms.get(i).width;
        }

        return width;
    }

    private static void align(CssLine line, CssStyle style, double width, boolean first, boolean last) {
        var indent = first ? style.textIndent.resolve(width) : 0;
        var free = width - indent - contentWidth(line.atoms);
        line.left = indent + switch (style.textAlign) {
            case RIGHT -> free;
            case CENTER -> free / 2;
            default -> 0;
        };
        if (style.textAlign != CssTextAlign.JUSTIFY || last || line.forced || free <= 0) {
            return;
        }

        var spaces = line.atoms.subList(0, line.lastContent(false) + 1).stream().filter(atom -> atom.kind == CssAtom.Kind.SPACE).toList();
        for (var space : spaces) {
            space.extra = free / spaces.size();
        }
    }

    /** The strut of a block: every line is at least as high as the block's own font and line height make it. */
    Extent strut(CssStyle style) {
        return extent(fonts.handle(style), style, 0);
    }

    /** The part of a text's inline box above and below the baseline: its content area with half the leading on each side. */
    private static Extent extent(FontMeasure font, CssStyle style, double shift) {
        var ascent = font.metrics().ascentEm() * style.fontSize;
        var descent = font.metrics().descentEm() * style.fontSize;

        // line-height: normal is the font file's own for an embedded font; 1.15 for a standard font, as browsers give Arial,
        // Helvetica, Times and Courier (the document model's 1.2 is Word's).
        var normal = font.isEmbedded() ? font.metrics().lineHeightEm() : 1.15;
        var halfLeading = (style.lineHeight(normal) - ascent - descent) / 2;
        return new Extent(ascent + halfLeading + shift, descent + halfLeading - shift);
    }

    /** The atoms of the inline content. */
    private List<CssAtom> atoms(List<CssInline> inlines, double width, CssMarker insideMarker, boolean intrinsic) {
        var atoms = new ArrayList<CssAtom>();
        if (insideMarker != null) {
            marker(insideMarker, atoms);
        }

        // A collapsible space after a collapsible space (also across inline elements) or at the start of the block is dropped.
        var afterSpace = true;
        for (var inline : inlines) {
            var style = inline.style;
            switch (inline) {
                case CssInline.LineBreak lineBreak -> {
                    atoms.add(new CssAtom(CssAtom.Kind.BREAK, style, inline.span));
                    afterSpace = true;
                }
                case CssInline.Floating floating -> {
                    var atom = new CssAtom(CssAtom.Kind.FLOAT, style, inline.span);
                    atom.box = floating.box;
                    if (intrinsic) {
                        var widths = layout.outerIntrinsic(floating.box);
                        atom.minWidth = widths.min();
                        atom.width = widths.max();
                    }

                    atoms.add(atom);
                }
                case CssInline.OutOfFlow positioned -> {
                    var atom = new CssAtom(CssAtom.Kind.OUT_OF_FLOW, style, inline.span);
                    atom.box = positioned.box;
                    atoms.add(atom);
                }
                case CssInline.InlineBlock block -> {
                    var atom = new CssAtom(CssAtom.Kind.INLINE_BLOCK, style, inline.span);
                    atom.box = block.box;
                    if (intrinsic) {
                        var widths = layout.outerIntrinsic(block.box);
                        atom.minWidth = widths.min();
                        atom.width = widths.max();
                    } else {
                        var size = layout.inlineBlockSize(block.box, width);
                        atom.containing = width;
                        atom.width = size.width();
                        atom.top = size.ascent() + style.baselineShift;
                        atom.bottom = size.height() - size.ascent() - style.baselineShift;
                    }

                    atoms.add(atom);
                    afterSpace = false;
                }
                case CssInline.Anchor anchor -> {
                    var atom = new CssAtom(CssAtom.Kind.ANCHOR, style, inline.span);
                    atom.text = anchor.name;
                    atom.set = anchor.set;
                    atoms.add(atom);
                }
                case CssInline.Image image -> {
                    var size = CssImageSize.resolve(image.image, style, width, layout.currentPageHeight());
                    var atom = new CssAtom(CssAtom.Kind.IMAGE, style, inline.span);
                    atom.tag = inline.tag;
                    atom.key = inline.key;
                    atom.image = image.image;
                    atom.width = size.width();
                    atom.imageHeight = size.height();
                    atom.top = size.height() + style.baselineShift;
                    atom.bottom = -style.baselineShift;
                    atoms.add(atom);
                    afterSpace = false;
                }
                case CssInline.Text text -> afterSpace = new TextRun(text, atoms, afterSpace).split();
            }
        }

        return atoms;
    }

    /** A text split into words and spaces. */
    private final class TextRun {
        private final CssInline.Text text;
        private final CssStyle style;
        private final List<CssAtom> atoms;
        private final FontMeasure font;
        private final Extent extent;
        private final StringBuilder word = new StringBuilder();
        private final StringBuilder spaces = new StringBuilder();
        private boolean afterSpace;

        TextRun(CssInline.Text text, List<CssAtom> atoms, boolean afterSpace) {
            this.text = text;
            this.atoms = atoms;
            this.afterSpace = afterSpace;
            style = text.style;
            font = fonts.handle(style);
            extent = extent(font, style, style.baselineShift);
        }

        /** Returns whether the text ends in a space a following one collapses into. */
        boolean split() {
            var value = transform(text.text.replace("\u00AD", ""), style.textTransform);
            for (var i = 0; i < value.length(); i++) {
                var c = value.charAt(i);
                var newline = c == '\n' || c == '\r' || c == '\f';
                if (newline && style.preservesNewlines()) {
                    addWord(false);
                    addSpaces();
                    if (c != '\r') {
                        atoms.add(new CssAtom(CssAtom.Kind.BREAK, null, null));
                    }

                    afterSpace = true;
                    continue;
                }

                if (c == ' ' || c == '\t' || newline) {
                    addWord(false);
                    if (style.preservesSpaces()) {
                        spaces.append(c == '\t' ? "        " : " ");
                    } else if (!afterSpace) {
                        addSpace(" ", true);
                        afterSpace = true;
                    }

                    continue;
                }

                addSpaces();
                word.append(c);
                afterSpace = false;

                // A line may break after a hyphen that follows a letter (UAX #14 class HY and U+2010).
                if ((c == '-' || c == '\u2010') && style.wraps() && word.length() > 1 && Character.isLetter(word.charAt(word.length() - 2))) {
                    addWord(true);
                }
            }

            addWord(false);
            addSpaces();
            return afterSpace;
        }

        private CssAtom atom(CssAtom.Kind kind, String content, double width) {
            var atom = new CssAtom(kind, style, text.span);
            atom.tag = text.tag;
            atom.key = text.key;
            atom.text = content;
            atom.font = font;
            atom.width = width;
            atom.top = extent.top;
            atom.bottom = extent.bottom;
            atoms.add(atom);
            return atom;
        }

        private void addWord(boolean breakAfter) {
            if (word.isEmpty()) {
                return;
            }

            var content = word.toString();
            var spacing = style.letterSpacing == 0 ? 0 : style.letterSpacing * GRAPHEME.matcher(content).results().count();
            atom(CssAtom.Kind.WORD, content, font.measure(content, style.fontSize) + spacing).breakAfter = breakAfter;
            word.setLength(0);
        }

        private void addSpaces() {
            if (!spaces.isEmpty()) {
                addSpace(spaces.toString(), false);
                spaces.setLength(0);
            }
        }

        private void addSpace(String content, boolean collapsible) {
            var atom = atom(CssAtom.Kind.SPACE, content, font.measure(content, style.fontSize) + (style.letterSpacing + style.wordSpacing) * content.length());
            atom.collapsible = collapsible;
            atom.breakAfter = style.wraps();
        }
    }

    private static String transform(String text, String transform) {
        return switch (transform) {
            case "uppercase" -> map(text, CssInlineLayout::upper);
            // Character by character as .NET's invariant casing: no final sigma, a dotted capital I keeps its form.
            case "lowercase" -> map(text, c -> c == 0x130 ? c : Character.toLowerCase(c));
            case "capitalize" -> {
                var chars = text.toCharArray();
                for (var i = 0; i < chars.length; i++) {
                    if (Character.isLetter(chars[i]) && (i == 0 || NetChar.isWhiteSpace(chars[i - 1]))) {
                        chars[i] = (char) upper(chars[i]);
                    }
                }

                yield new String(chars);
            }
            default -> text;
        };
    }

    private static String map(String text, IntUnaryOperator mapping) {
        return text.codePoints().map(mapping).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    /** Upper case as .NET's invariant casing: the dotless i and the long s keep their form. */
    private static int upper(int c) {
        return c == 0x131 || c == 0x17F ? c : Character.toUpperCase(c);
    }

    /** An inside marker: a bullet shape, or the marker text, followed by a space. */
    private void marker(CssMarker marker, List<CssAtom> atoms) {
        var style = marker.style;
        var font = fonts.handle(style);
        var extent = extent(font, style, 0);
        var space = font.measure(" ", style.fontSize);
        var bullet = CssMarkers.isBullet(marker.type);
        var text = bullet ? marker.type : CssMarkers.text(marker.type, marker.ordinal);
        for (var content : bullet ? List.of(text) : List.of(text, " ")) {
            var atom = new CssAtom(bullet ? CssAtom.Kind.BULLET : content.equals(" ") ? CssAtom.Kind.SPACE : CssAtom.Kind.WORD, style, null);
            atom.text = content;
            atom.font = font;
            atom.width = bullet ? style.fontSize * BULLET_SIZE + space : content.equals(" ") ? space : font.measure(content, style.fontSize);
            atom.top = extent.top;
            atom.bottom = extent.bottom;
            if (!bullet && marker.tag != null) {
                atom.tag = marker.tag;
                atom.key = marker.tag.key();
            }

            atoms.add(atom);
        }
    }
}
