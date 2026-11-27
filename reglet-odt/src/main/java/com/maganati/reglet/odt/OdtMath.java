package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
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
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.internal.MathLayout;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * An {@link Equation} as an ODF formula object (ADR-0031): a frame with {@code draw:object} that points at the sub
 * document {@code Object N} holding MathML.
 */
final class OdtMath {
    static final String FORMULA_MEDIA_TYPE = "application/vnd.oasis.opendocument.formula";
    static final String MATH_ML_NAMESPACE = "http://www.w3.org/1998/Math/MathML";
    private static final double BASE_SIZE = 12;
    private static final XNamespace ML = XNamespace.get(MATH_ML_NAMESPACE);

    private OdtMath() {}

    /** The equations of the body in document order with their object names; numbered after charts and objects. */
    static Map<Equation, String> collect(PortableDocument document, int firstNumber) {
        Map<Equation, String> names = new LinkedHashMap<>();
        int number = firstNumber;
        for (Section section : document.sections()) {
            for (Equation equation : OdtCharts.enumerate(Equation.class, section.blocks())) {
                names.put(equation, "Object " + number++);
            }
        }
        return names;
    }

    static boolean has(List<Block> blocks) {
        return !OdtCharts.enumerate(Equation.class, blocks).isEmpty();
    }

    static void writeParts(OdtPackageWriter packageWriter, Map<Equation, String> equations) {
        equations.forEach((equation, name) -> {
            packageWriter.addDirectoryEntry(name, FORMULA_MEDIA_TYPE);
            packageWriter.addXmlPart(name + "/content.xml", writer -> {
                writer.writeStartElement("math", "math", MATH_ML_NAMESPACE);
                writer.writeStartElement("math", "semantics", MATH_ML_NAMESPACE);
                writeNode(writer, equation.root());
                writer.writeEndElement();
                writer.writeEndElement();
            });
        });
    }

    private static String cm(double points) {
        return NetFormat.fixed(points / 72 * 2.54, 4) + "cm";
    }

    static void writePlacement(XmlWriter writer, Equation equation, String objectName) {
        MathLayout.Box box = new MathLayout(MathLayout::estimateWidth).layout(equation.root(), BASE_SIZE);
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, alignmentStyle(equation.alignment()));
        writer.writeStartElement("draw", "frame", OdtNamespaces.DRAW);
        writer.writeAttributeString("draw", "name", OdtNamespaces.DRAW, "Equation " + objectName.substring("Object ".length()));
        writer.writeAttributeString("text", "anchor-type", OdtNamespaces.TEXT, "as-char");
        writer.writeAttributeString("svg", "width", OdtNamespaces.SVG, cm(Math.max(1, box.width)));
        writer.writeAttributeString("svg", "height", OdtNamespaces.SVG, cm(Math.max(1, box.height())));
        writer.writeStartElement("draw", "object", OdtNamespaces.DRAW);
        writer.writeAttributeString("xlink", "href", OdtNamespaces.XLINK, "./" + objectName);
        writer.writeAttributeString("xlink", "type", OdtNamespaces.XLINK, "simple");
        writer.writeAttributeString("xlink", "show", OdtNamespaces.XLINK, "embed");
        writer.writeAttributeString("xlink", "actuate", OdtNamespaces.XLINK, "onLoad");
        writer.writeEndElement();
        if (equation.altText() != null && !equation.altText().isEmpty()) {
            writer.writeElementString("svg", "title", OdtNamespaces.SVG, XmlText.clean(equation.altText(), InvalidXmlCharacterBehavior.REPLACE));
        }
        writer.writeEndElement();
        writer.writeEndElement();
    }

    /** The paragraph style that aligns an equation (centred unless it asks for left or right). */
    static String alignmentStyle(TextAlignment alignment) {
        if (alignment == TextAlignment.LEFT) {
            return "MathLeft";
        }
        return alignment == TextAlignment.RIGHT ? "MathRight" : "MathCenter";
    }

    /** The alignment an equation paragraph style stands for; null for any other style (centred). */
    static TextAlignment alignmentOf(String styleName) {
        if ("MathLeft".equals(styleName)) {
            return TextAlignment.LEFT;
        }
        return "MathRight".equals(styleName) ? TextAlignment.RIGHT : null;
    }

    /** The three automatic paragraph styles of equation paragraphs. */
    static void writeAlignmentStyles(XmlWriter writer) {
        String[][] styles = {{"MathLeft", "start"}, {"MathCenter", "center"}, {"MathRight", "end"}};
        for (String[] style : styles) {
            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, style[0]);
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "paragraph");
            writer.writeStartElement("style", "paragraph-properties", OdtNamespaces.STYLE);
            writer.writeAttributeString("fo", "text-align", OdtNamespaces.FO, style[1]);
            writer.writeEndElement();
            writer.writeEndElement();
        }
    }

    private static void leaf(XmlWriter writer, String name, String text, String variant) {
        writer.writeStartElement("math", name, MATH_ML_NAMESPACE);
        if (variant != null) {
            writer.writeAttributeString("mathvariant", variant);
        }
        writer.writeString(XmlText.clean(text, InvalidXmlCharacterBehavior.REPLACE));
        writer.writeEndElement();
    }

    private static void wrapped(XmlWriter writer, String name, MathNode... children) {
        writer.writeStartElement("math", name, MATH_ML_NAMESPACE);
        for (MathNode child : children) {
            if (child != null) {
                writeNode(writer, child);
            }
        }
        writer.writeEndElement();
    }

    private static void writeNode(XmlWriter writer, MathNode node) {
        if (node instanceof MathText text) {
            String value = text.text();
            if (text.style() == MathTextStyle.ITALIC) {
                leaf(writer, "mi", value, "italic");
            } else if (value.chars().allMatch(c -> Character.isDigit(c) || c == '.')) {
                leaf(writer, "mn", value, null);
            } else if (value.chars().allMatch(Character::isLetter)) {
                leaf(writer, "mi", value, "normal");
            } else {
                leaf(writer, value.length() == 1 ? "mo" : "mtext", value, null);
            }
        } else if (node instanceof MathRow row) {
            wrapped(writer, "mrow", row.items().toArray(MathNode[]::new));
        } else if (node instanceof MathFraction fraction) {
            wrapped(writer, "mfrac", fraction.numerator(), fraction.denominator());
        } else if (node instanceof MathScript script) {
            String name = script.superscript() != null && script.subscript() != null ? "msubsup"
                    : script.superscript() != null ? "msup" : "msub";
            wrapped(writer, name, script.base(), script.subscript(), script.superscript());
        } else if (node instanceof MathRadical radical) {
            if (radical.degree() == null) {
                wrapped(writer, "msqrt", radical.radicand());
            } else {
                wrapped(writer, "mroot", radical.radicand(), radical.degree());
            }
        } else if (node instanceof MathNary nary) {
            writer.writeStartElement("math", "mrow", MATH_ML_NAMESPACE);
            boolean lower = nary.lower() != null;
            boolean upper = nary.upper() != null;
            String name;
            if (!lower && !upper) {
                name = null;
            } else if (nary.limitsAbove()) {
                name = lower && upper ? "munderover" : lower ? "munder" : "mover";
            } else {
                name = lower && upper ? "msubsup" : lower ? "msub" : "msup";
            }
            if (name == null) {
                leaf(writer, "mo", String.valueOf(nary.operator()), null);
            } else {
                writer.writeStartElement("math", name, MATH_ML_NAMESPACE);
                writer.writeStartElement("math", "mo", MATH_ML_NAMESPACE);
                writer.writeAttributeString("stretchy", "false");
                writer.writeString(String.valueOf(nary.operator()));
                writer.writeEndElement();
                if (nary.lower() != null) {
                    writeNode(writer, nary.lower());
                }
                if (nary.upper() != null) {
                    writeNode(writer, nary.upper());
                }
                writer.writeEndElement();
            }
            writeNode(writer, nary.body());
            writer.writeEndElement();
        } else if (node instanceof MathDelimiter delimiter) {
            writer.writeStartElement("math", "mfenced", MATH_ML_NAMESPACE);
            writer.writeAttributeString("open", delimiter.open() != null ? delimiter.open().toString() : "");
            writer.writeAttributeString("close", delimiter.close() != null ? delimiter.close().toString() : "");
            writer.writeAttributeString("separators", ",");
            for (MathNode item : delimiter.items()) {
                writeNode(writer, item);
            }
            writer.writeEndElement();
        }
    }

    /** Reads the root of a formula part; null when it is not MathML. */
    static Equation read(XElement root, String altText, Consumer<String> warn) {
        if (root.name() != ML.name("math")) {
            return null;
        }

        XElement holder = root.element(ML.name("semantics"));
        if (holder == null) {
            holder = root;
        }
        Reader reader = new Reader(warn);
        try {
            return new Equation(reader.content(withoutAnnotations(holder.elements()))).withAltText(altText);
        } catch (IllegalArgumentException exception) {
            // Too large for the model: this formula is left out, the rest of the document stays readable.
            warn.accept("ODT: a formula has more than " + MathNode.MAX_NODES + " nodes or " + MathNode.MAX_DEPTH + " levels and is not mapped.");
            return null;
        }
    }

    private static List<XElement> withoutAnnotations(List<XElement> elements) {
        List<XElement> result = new ArrayList<>();
        for (XElement element : elements) {
            if (element.name() != ML.name("annotation") && element.name() != ML.name("annotation-xml")) {
                result.add(element);
            }
        }
        return result;
    }

    private static final class Reader {
        private final Consumer<String> warn;
        private int count;

        Reader(Consumer<String> warn) {
            this.warn = warn;
        }

        private record NaryHead(char operator, MathNode lower, MathNode upper) {}

        MathNode content(List<XElement> list) {
            List<MathNode> items = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) {
                if (++count > MathNode.MAX_NODES) {
                    warn.accept("ODT: a formula is too large and is cut off when reading.");
                    break;
                }

                XElement e = list.get(i);
                NaryHead head = naryHead(e);
                if (head != null) {
                    MathNode body = empty();
                    if (i + 1 < list.size()) {
                        MathNode next = node(list.get(++i));
                        body = next != null ? next : empty();
                    }
                    items.add(new MathNary(head.operator(), body, head.lower(), head.upper()));
                    continue;
                }

                MathNode node = node(e);
                if (node != null) {
                    items.add(node);
                }
            }

            return switch (items.size()) {
                case 0 -> empty();
                case 1 -> items.get(0);
                default -> new MathRow(items);
            };
        }

        private static MathNode empty() {
            return new MathText(" ", MathTextStyle.NORMAL);
        }

        private NaryHead naryHead(XElement e) {
            String kind = e.name().localName();
            if (e.name().namespace() != ML || !List.of("munderover", "munder", "mover", "msubsup", "msub", "msup").contains(kind)) {
                return null;
            }
            List<XElement> children = e.elements();
            if (children.isEmpty()) {
                return null;
            }
            XElement first = children.get(0);
            if (first.name() != ML.name("mo") || first.value().length() != 1 || MathNary.OPERATORS.indexOf(first.value().charAt(0)) < 0) {
                return null;
            }

            List<XElement> rest = children.subList(1, children.size());
            char operator = first.value().charAt(0);
            return switch (kind) {
                case "munderover", "msubsup" -> new NaryHead(operator, arg(rest, 0), arg(rest, 1));
                case "munder", "msub" -> new NaryHead(operator, arg(rest, 0), null);
                default -> new NaryHead(operator, null, arg(rest, 0));
            };
        }

        private MathNode arg(List<XElement> rest, int index) {
            return index < rest.size() ? node(rest.get(index)) : null;
        }

        private MathNode child(XElement parent, int index) {
            List<XElement> children = parent.elements();
            if (index >= children.size()) {
                return empty();
            }
            MathNode node = node(children.get(index));
            return node != null ? node : empty();
        }

        private MathNode node(XElement e) {
            if (e.name().namespace() != ML) {
                return null;
            }

            String name = e.name().localName();
            switch (name) {
                case "mi": {
                    String variant = e.attributeValue(XName.of("mathvariant"));
                    String value = e.value();
                    if (value.isEmpty()) {
                        return null;
                    }
                    MathTextStyle style = "normal".equals(variant) ? MathTextStyle.NORMAL
                            : "italic".equals(variant) ? MathTextStyle.ITALIC
                            : value.length() == 1 ? MathTextStyle.ITALIC : MathTextStyle.NORMAL;
                    return new MathText(value, style);
                }
                case "mn", "mo", "mtext":
                    return e.value().isEmpty() ? null : new MathText(e.value(), MathTextStyle.NORMAL);
                case "mrow", "mstyle", "mpadded":
                    return group(e);
                case "mfrac":
                    return new MathFraction(child(e, 0), child(e, 1));
                case "msup":
                    return new MathScript(child(e, 0), child(e, 1), null);
                case "msub":
                    return new MathScript(child(e, 0), null, child(e, 1));
                case "msubsup":
                    return new MathScript(child(e, 0), child(e, 2), child(e, 1));
                case "msqrt":
                    return new MathRadical(content(e.elements()));
                case "mroot":
                    return new MathRadical(child(e, 0), child(e, 1));
                case "mfenced": {
                    String openText = e.attributeValue(XName.of("open"));
                    String closeText = e.attributeValue(XName.of("close"));
                    Character open = bracket(openText != null ? openText : "(");
                    Character close = bracket(closeText != null ? closeText : ")");
                    List<MathNode> items = new ArrayList<>();
                    for (XElement child : e.elements()) {
                        MathNode node = node(child);
                        items.add(node != null ? node : empty());
                    }
                    return new MathDelimiter(open, close, items.isEmpty() ? List.of(empty()) : items);
                }
                case "semantics":
                    return content(withoutAnnotations(e.elements()));
                case "annotation", "annotation-xml", "mspace":
                    return null;
                default:
                    warn.accept("ODT: the formula element 'math:" + name + "' is not mapped when reading; its text is kept.");
                    return e.value().isEmpty() ? null : new MathText(e.value(), MathTextStyle.NORMAL);
            }
        }

        private static Character bracket(String value) {
            return value.length() == 1 && MathDelimiter.BRACKETS.indexOf(value.charAt(0)) >= 0 ? value.charAt(0) : null;
        }

        /** An {@code mrow}; one that starts and ends with matching bracket operators is a delimiter. */
        private MathNode group(XElement row) {
            List<XElement> children = row.elements();
            if (children.size() >= 2 && children.get(0).name() == ML.name("mo") && children.get(children.size() - 1).name() == ML.name("mo")) {
                Character open = bracket(children.get(0).value());
                Character close = bracket(children.get(children.size() - 1).value());
                if (open != null && close != null && "([{⌊⌈⟨|‖".indexOf(open) >= 0 && ")]}⌋⌉⟩|‖".indexOf(close) >= 0) {
                    List<List<XElement>> items = new ArrayList<>();
                    items.add(new ArrayList<>());
                    for (XElement inner : children.subList(1, children.size() - 1)) {
                        if (inner.name() == ML.name("mo") && inner.value().equals(",")) {
                            items.add(new ArrayList<>());
                        } else {
                            items.get(items.size() - 1).add(inner);
                        }
                    }
                    List<MathNode> nodes = new ArrayList<>();
                    for (List<XElement> item : items) {
                        nodes.add(content(item));
                    }
                    return new MathDelimiter(open, close, nodes);
                }
            }
            return content(children);
        }
    }
}
