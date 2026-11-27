package com.maganati.reglet.docx;

import com.maganati.reglet.Equation;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.MathDelimiter;
import com.maganati.reglet.MathFraction;
import com.maganati.reglet.MathNary;
import com.maganati.reglet.MathNode;
import com.maganati.reglet.MathRadical;
import com.maganati.reglet.MathRow;
import com.maganati.reglet.MathScript;
import com.maganati.reglet.MathText;
import com.maganati.reglet.MathTextStyle;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** An {@link Equation} as Office Math (OMML, ADR-0031): {@code m:oMathPara} with one {@code m:oMath}. */
final class DocxMath {
    static final String MATH_NAMESPACE = "http://schemas.openxmlformats.org/officeDocument/2006/math";
    private static final XNamespace M = XNamespace.get(MATH_NAMESPACE);
    private static final String WML = DocxConstants.WORDPROCESSING_ML;

    private DocxMath() {}

    static void write(XmlWriter writer, Equation equation) {
        write(writer, equation, false);
    }

    static void write(XmlWriter writer, Equation equation, boolean leadingEmptyRun) {
        writer.writeStartElement("w", "p", WML);
        if (leadingEmptyRun) {
            writer.writeStartElement("w", "r", WML);
            writer.writeStartElement("w", "t", WML);
            writer.writeEndElement();
            writer.writeEndElement();
        }

        writer.writeStartElement("m", "oMathPara", MATH_NAMESPACE);
        writer.writeStartElement("m", "oMathParaPr", MATH_NAMESPACE);
        writer.writeStartElement("m", "jc", MATH_NAMESPACE);
        TextAlignment alignment = equation.alignment();
        writer.writeAttributeString("m", "val", MATH_NAMESPACE,
                alignment == TextAlignment.LEFT ? "left" : alignment == TextAlignment.RIGHT ? "right" : "center");
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeStartElement("m", "oMath", MATH_NAMESPACE);
        writeNode(writer, equation.root());
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void start(XmlWriter writer, String name) {
        writer.writeStartElement("m", name, MATH_NAMESPACE);
    }

    private static void val(XmlWriter writer, String name, String value) {
        start(writer, name);
        writer.writeAttributeString("m", "val", MATH_NAMESPACE, value);
        writer.writeEndElement();
    }

    private static void argument(XmlWriter writer, String name, MathNode node) {
        start(writer, name);
        if (node != null) {
            writeNode(writer, node);
        }
        writer.writeEndElement();
    }

    private static void writeNode(XmlWriter writer, MathNode node) {
        switch (node) {
            case MathText text -> {
                start(writer, "r");
                start(writer, "rPr");
                val(writer, "sty", text.style() == MathTextStyle.ITALIC ? "i" : "p");
                writer.writeEndElement();
                start(writer, "t");
                writer.writeAttributeString("xml", "space", null, "preserve");
                writer.writeString(XmlText.clean(text.text(), InvalidXmlCharacterBehavior.REPLACE));
                writer.writeEndElement();
                writer.writeEndElement();
            }
            case MathRow row -> {
                for (MathNode item : row.items()) {
                    writeNode(writer, item);
                }
            }
            case MathFraction fraction -> {
                start(writer, "f");
                argument(writer, "num", fraction.numerator());
                argument(writer, "den", fraction.denominator());
                writer.writeEndElement();
            }
            case MathScript script -> {
                String name = script.superscript() != null && script.subscript() != null ? "sSubSup" : script.superscript() != null ? "sSup" : "sSub";
                start(writer, name);
                argument(writer, "e", script.base());
                if (script.subscript() != null) {
                    argument(writer, "sub", script.subscript());
                }
                if (script.superscript() != null) {
                    argument(writer, "sup", script.superscript());
                }
                writer.writeEndElement();
            }
            case MathRadical radical -> {
                start(writer, "rad");
                start(writer, "radPr");
                if (radical.degree() == null) {
                    val(writer, "degHide", "1");
                }
                writer.writeEndElement();
                argument(writer, "deg", radical.degree());
                argument(writer, "e", radical.radicand());
                writer.writeEndElement();
            }
            case MathNary nary -> {
                start(writer, "nary");
                start(writer, "naryPr");
                val(writer, "chr", String.valueOf(nary.operator()));
                val(writer, "limLoc", nary.limitsAbove() ? "undOvr" : "subSup");
                if (nary.lower() == null) {
                    val(writer, "subHide", "1");
                }
                if (nary.upper() == null) {
                    val(writer, "supHide", "1");
                }
                writer.writeEndElement();
                argument(writer, "sub", nary.lower());
                argument(writer, "sup", nary.upper());
                argument(writer, "e", nary.body());
                writer.writeEndElement();
            }
            case MathDelimiter delimiter -> {
                start(writer, "d");
                start(writer, "dPr");
                val(writer, "begChr", delimiter.open() != null ? delimiter.open().toString() : "");
                val(writer, "sepChr", ",");
                val(writer, "endChr", delimiter.close() != null ? delimiter.close().toString() : "");
                writer.writeEndElement();
                for (MathNode item : delimiter.items()) {
                    argument(writer, "e", item);
                }
                writer.writeEndElement();
            }
        }
    }

    private static String mval(XElement parent, String child) {
        XElement element = parent != null ? parent.element(M.name(child)) : null;
        return element != null ? element.attributeValue(M.name("val")) : null;
    }

    /** Reads an {@code m:oMathPara} or {@code m:oMath}; null (with a warning) when it holds nothing readable. */
    static Equation read(XElement element, Consumer<String> warn) {
        XElement math = element.name().equals(M.name("oMath")) ? element : element.element(M.name("oMath"));
        if (math == null) {
            return null;
        }

        String alignment = mval(element.element(M.name("oMathParaPr")), "jc");
        Reader reader = new Reader(warn);
        try {
            return new Equation(reader.content(math))
                    .withAlignment("left".equals(alignment) ? TextAlignment.LEFT : "right".equals(alignment) ? TextAlignment.RIGHT : null);
        } catch (IllegalArgumentException e) {
            // Too large for the model: this formula is left out, the rest of the document stays readable.
            warn.accept("DOCX: a formula has more than " + MathNode.MAX_NODES + " nodes or " + MathNode.MAX_DEPTH + " levels and is not mapped.");
            return null;
        }
    }

    private static final class Reader {
        private final Consumer<String> warn;
        private int count;

        Reader(Consumer<String> warn) {
            this.warn = warn;
        }

        MathNode content(XElement parent) {
            List<MathNode> items = new ArrayList<>();
            for (XElement child : parent.elements()) {
                if (++count > MathNode.MAX_NODES) {
                    warn.accept("DOCX: an equation is too large and is cut off when reading.");
                    break;
                }

                MathNode node = node(child);
                if (node != null) {
                    items.add(node);
                }
            }

            return switch (items.size()) {
                case 0 -> new MathText(" ", MathTextStyle.NORMAL);
                case 1 -> items.get(0);
                default -> new MathRow(items);
            };
        }

        private static String concatText(List<XElement> elements) {
            StringBuilder builder = new StringBuilder();
            for (XElement t : elements) {
                builder.append(t.value());
            }
            return builder.toString();
        }

        private MathNode node(XElement e) {
            String name = e.name().localName();
            if (!e.name().namespace().equals(M)) {
                return null;
            }

            switch (name) {
                case "r": {
                    String text = concatText(e.elements(M.name("t")));
                    if (text.isEmpty()) {
                        return null;
                    }

                    XElement rPr = e.element(M.name("rPr"));
                    String sty = mval(rPr, "sty");
                    boolean normal = rPr != null && rPr.element(M.name("nor")) != null;
                    MathTextStyle style = normal || "p".equals(sty) || "b".equals(sty) ? MathTextStyle.NORMAL
                            : "i".equals(sty) || "bi".equals(sty) ? MathTextStyle.ITALIC : null;
                    return new MathText(text, style);
                }
                case "f":
                    return new MathFraction(arg(e, "num"), arg(e, "den"));
                case "sSup":
                    return new MathScript(arg(e, "e"), arg(e, "sup"), null);
                case "sSub":
                    return new MathScript(arg(e, "e"), null, arg(e, "sub"));
                case "sSubSup":
                    return new MathScript(arg(e, "e"), arg(e, "sup"), arg(e, "sub"));
                case "rad":
                    return new MathRadical(arg(e, "e"), flag(e.element(M.name("radPr")), "degHide") ? null : arg(e, "deg"));
                case "nary": {
                    XElement pr = e.element(M.name("naryPr"));
                    String chr = mval(pr, "chr");
                    if (chr == null) {
                        chr = "∫";
                    }
                    char op = chr.length() == 1 && MathNary.OPERATORS.indexOf(chr.charAt(0)) >= 0 ? chr.charAt(0) : '∫';
                    if (!String.valueOf(op).equals(chr)) {
                        warn.accept("DOCX: the n-ary operator '" + chr + "' is read as an integral sign.");
                    }

                    return new MathNary(op, arg(e, "e"), flag(pr, "subHide") ? null : arg(e, "sub"), flag(pr, "supHide") ? null : arg(e, "sup"));
                }
                case "d": {
                    XElement pr = e.element(M.name("dPr"));
                    Character open = bracket(pr, "begChr", '(');
                    Character close = bracket(pr, "endChr", ')');
                    String sep = mval(pr, "sepChr");
                    if (!",".equals(sep != null ? sep : "|")) {
                        warn.accept("DOCX: a separator other than a comma in brackets is read as a comma.");
                    }

                    List<MathNode> items = new ArrayList<>();
                    for (XElement item : e.elements(M.name("e"))) {
                        items.add(content(item));
                    }
                    return new MathDelimiter(open, close, items.isEmpty() ? List.of(new MathText(" ", MathTextStyle.NORMAL)) : items);
                }
                case "func": {
                    XElement fName = e.element(M.name("fName"));
                    MathNode function = content(fName != null ? fName : new XElement(M.name("fName")));
                    return new MathRow(List.of(function, arg(e, "e")));
                }
                case "oMathParaPr", "ctrlPr", "rPr", "fPr", "radPr", "naryPr", "dPr":
                    return null;
                default: {
                    warn.accept("DOCX: the equation element 'm:" + name + "' is not mapped when reading; its text is kept.");
                    String text = concatText(e.descendants(M.name("t")));
                    return text.isEmpty() ? null : new MathText(text, MathTextStyle.NORMAL);
                }
            }
        }

        private MathNode arg(XElement parent, String name) {
            XElement element = parent.element(M.name(name));
            return content(element != null ? element : new XElement(M.name(name)));
        }

        private static boolean flag(XElement properties, String name) {
            XElement element = properties != null ? properties.element(M.name(name)) : null;
            String value = element != null ? element.attributeValue(M.name("val")) : null;
            return "1".equals(value) || "true".equals(value) || "on".equals(value) || (element != null && value == null);
        }

        private static Character bracket(XElement properties, String name, char fallback) {
            XElement element = properties != null ? properties.element(M.name(name)) : null;
            if (element == null) {
                return fallback;
            }

            String value = element.attributeValue(M.name("val"));
            if (value == null) {
                value = "";
            }
            return value.length() == 1 && MathDelimiter.BRACKETS.indexOf(value.charAt(0)) >= 0 ? value.charAt(0) : null;
        }
    }
}
