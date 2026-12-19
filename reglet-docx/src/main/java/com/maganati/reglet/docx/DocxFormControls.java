package com.maganati.reglet.docx;

import com.maganati.reglet.FormField;
import com.maganati.reglet.FormFieldKind;
import com.maganati.reglet.Length;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * {@link FormField} as a content control ({@code w:sdt}, ADR-0024): text, drop-down list and check box. Word has no
 * radio button control, so a radio button is written as a check box whose tag says {@code pd-radio:name=value};
 * reading restores it.
 */
final class DocxFormControls {
    static final String WORD2010_NAMESPACE = DocxConstants.WORD2010_NAMESPACE;

    private static final String RADIO_TAG = "pd-radio:";
    private static final String WML = DocxConstants.WORDPROCESSING_ML;
    private static final XNamespace W = XNamespace.get(WML);
    private static final XNamespace W14 = XNamespace.get(WORD2010_NAMESPACE);

    private DocxFormControls() {}

    /** Writes the control as a paragraph that holds it; reports what Word cannot keep. */
    static void write(XmlWriter writer, FormField field, DocxWriteContext context) {
        UnaryOperator<String> clean = text -> XmlText.clean(text, context.xmlBehavior);
        if (field.required() || field.maxLength() != null) {
            context.handler.report("DOCX: 'Required' and 'MaxLength' of the form field '" + field.name() + "' are not written (a content control has neither).");
        }

        boolean radio = field.kind() == FormFieldKind.RADIO_BUTTON;
        if (radio) {
            context.handler.report("DOCX: the radio button '" + field.name() + "' is written as a check box; Word has no radio button control, the group is restored when reading.");
        }

        boolean checkBox = radio || field.kind() == FormFieldKind.CHECK_BOX;
        String text = checkBox ? (field.checked() ? "☒" : "☐") : (field.value() != null ? field.value() : "");
        boolean placeholder = !checkBox && text.isEmpty();
        if (placeholder) {
            text = field.placeholder() != null ? field.placeholder() : field.toolTip() != null ? field.toolTip() : field.name();
        }

        writer.writeStartElement("w", "p", WML);
        writer.writeStartElement("w", "sdt", WML);
        writer.writeStartElement("w", "sdtPr", WML);
        if (field.toolTip() != null && !field.toolTip().isEmpty()) {
            writer.writeStartElement("w", "alias", WML);
            writer.writeAttributeString("w", "val", WML, clean.apply(field.toolTip()));
            writer.writeEndElement();
        }

        writer.writeStartElement("w", "tag", WML);
        writer.writeAttributeString("w", "val", WML, clean.apply(radio ? RADIO_TAG + field.name() + "=" + nullToEmpty(field.exportValue()) : field.name()));
        writer.writeEndElement();
        writer.writeStartElement("w", "id", WML);
        writer.writeAttributeString("w", "val", WML, Integer.toString(context.nextSdtId()));
        writer.writeEndElement();
        if (field.readOnly()) {
            writer.writeStartElement("w", "lock", WML);
            writer.writeAttributeString("w", "val", WML, "sdtContentLocked");
            writer.writeEndElement();
        }

        if (placeholder) {
            writer.writeElementString("w", "showingPlcHdr", WML, null);
        }

        switch (field.kind()) {
            case TEXT -> {
                writer.writeStartElement("w", "text", WML);
                if (field.multiline()) {
                    writer.writeAttributeString("w", "multiLine", WML, "1");
                }
                writer.writeEndElement();
            }
            case DROP_DOWN -> {
                writer.writeStartElement("w", "dropDownList", WML);
                for (String option : field.options()) {
                    writer.writeStartElement("w", "listItem", WML);
                    writer.writeAttributeString("w", "displayText", WML, clean.apply(option));
                    writer.writeAttributeString("w", "value", WML, clean.apply(option));
                    writer.writeEndElement();
                }
                writer.writeEndElement();
            }
            default -> {
                writer.writeStartElement("w14", "checkbox", WORD2010_NAMESPACE);
                writeState(writer, "checked", field.checked() ? "1" : "0", null);
                writeState(writer, "checkedState", "2612", "MS Gothic");
                writeState(writer, "uncheckedState", "2610", "MS Gothic");
                writer.writeEndElement();
            }
        }

        writer.writeEndElement(); // sdtPr
        writer.writeStartElement("w", "sdtContent", WML);
        writer.writeStartElement("w", "r", WML);
        if (checkBox || placeholder || field.fontSize() != null) {
            writer.writeStartElement("w", "rPr", WML);
            if (checkBox) {
                writer.writeStartElement("w", "rFonts", WML);
                for (String attribute : new String[] { "ascii", "eastAsia", "hAnsi" }) {
                    writer.writeAttributeString("w", attribute, WML, "MS Gothic");
                }
                writer.writeEndElement();
            }

            if (placeholder) {
                writer.writeStartElement("w", "color", WML);
                writer.writeAttributeString("w", "val", WML, "808080");
                writer.writeEndElement();
            }

            if (field.fontSize() != null) {
                writer.writeStartElement("w", "sz", WML);
                writer.writeAttributeString("w", "val", WML, Long.toString(DocxUnits.scaled(field.fontSize().points(), 2)));
                writer.writeEndElement();
            }
            writer.writeEndElement();
        }

        // Several lines of a multi-line text are separate lines of the run.
        String[] lines = clean.apply(text).split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                writer.writeElementString("w", "br", WML, null);
            }

            writer.writeStartElement("w", "t", WML);
            writer.writeAttributeString("xml", "space", null, "preserve");
            writer.writeString(trimEnd(lines[i], '\r'));
            writer.writeEndElement();
        }

        writer.writeEndElement(); // r
        writer.writeEndElement(); // sdtContent
        writer.writeEndElement(); // sdt
        writer.writeEndElement(); // p
    }

    private static String nullToEmpty(String text) {
        return text != null ? text : "";
    }

    private static String trimEnd(String text, char c) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == c) {
            end--;
        }
        return text.substring(0, end);
    }

    private static void writeState(XmlWriter writer, String name, String value, String font) {
        writer.writeStartElement("w14", name, WORD2010_NAMESPACE);
        writer.writeAttributeString("w14", "val", WORD2010_NAMESPACE, value);
        if (font != null) {
            writer.writeAttributeString("w14", "font", WORD2010_NAMESPACE, font);
        }
        writer.writeEndElement();
    }

    private static String val(XElement parent, XNamespace ns, String child) {
        XElement element = parent != null ? parent.element(ns.name(child)) : null;
        return element != null ? element.attributeValue(ns.name("val")) : null;
    }

    /**
     * Reads a content control that is a text, drop-down or check box control as a form field; null for any other
     * control (its content is then read as text) or when its data cannot form a field.
     */
    static FormField tryRead(XElement sdt) {
        XElement properties = sdt.element(W.name("sdtPr"));
        if (properties == null) {
            return null;
        }

        // A temporary control showing its placeholder is a placeholder in the text (LibreOffice writes its placeholder
        // fields so): it is read as its text, as the ODT reader reads text:placeholder, not as an empty form field.
        if (properties.element(W.name("temporary")) != null && properties.element(W.name("showingPlcHdr")) != null) {
            return null;
        }

        XElement content = sdt.element(W.name("sdtContent"));
        String tag = val(properties, W, "tag");
        String id = val(properties, W, "id");
        String alias = val(properties, W, "alias");
        boolean showingPlaceholder = properties.element(W.name("showingPlcHdr")) != null;
        String shown = showingPlaceholder ? null : textOf(content);
        String name = fieldName(tag, alias, id);
        // The placeholder Word shows; Reglet's own stand-in (the tooltip or the name) is not one.
        String placeholderText = showingPlaceholder ? textOf(content) : null;
        String placeholder = placeholderText == null || placeholderText.isBlank() || placeholderText.equals(alias) || placeholderText.equals(name) ? null : placeholderText;
        String lock = val(properties, W, "lock");
        boolean readOnly = "sdtContentLocked".equals(lock) || "contentLocked".equals(lock);
        Length fontSize = null;
        if (content != null) {
            for (XElement sz : content.descendants(W.name("sz"))) {
                double points = parseHalfPoints(sz.attributeValue(W.name("val")));
                if (points > 0) {
                    fontSize = Length.fromPoints(points);
                    break;
                }
            }
        }
        try {
            XElement checkbox = properties.element(W14.name("checkbox"));
            if (checkbox != null) {
                String value = val(checkbox, W14, "checked");
                boolean isChecked = "1".equals(value) || "true".equals(value) || "on".equals(value);
                if (tag != null && tag.startsWith(RADIO_TAG)) {
                    String rest = tag.substring(RADIO_TAG.length());
                    int cut = rest.lastIndexOf('=');
                    if (cut > 0) {
                        String group = safe(rest.substring(0, cut));
                        return new FormField(FormFieldKind.RADIO_BUTTON, group != null ? group : name)
                                .withExportValue(rest.substring(cut + 1))
                                .withChecked(isChecked)
                                .withReadOnly(readOnly)
                                .withToolTip(alias);
                    }
                }

                return new FormField(FormFieldKind.CHECK_BOX, name).withChecked(isChecked).withReadOnly(readOnly).withToolTip(alias);
            }

            XElement text = properties.element(W.name("text"));
            if (text != null) {
                String multiLine = text.attributeValue(W.name("multiLine"));
                return new FormField(FormFieldKind.TEXT, name)
                        .withValue(shown == null || shown.isEmpty() ? null : shown)
                        .withMultiline("1".equals(multiLine) || "true".equals(multiLine) || "on".equals(multiLine))
                        .withReadOnly(readOnly)
                        .withToolTip(alias)
                        .withFontSize(fontSize)
                        .withPlaceholder(placeholder);
            }

            XElement list = properties.element(W.name("dropDownList"));
            if (list == null) {
                list = properties.element(W.name("comboBox"));
            }
            if (list != null) {
                List<String> options = new ArrayList<>();
                for (XElement item : list.elements(W.name("listItem"))) {
                    String option = item.attributeValue(W.name("displayText"));
                    if (option == null) {
                        option = item.attributeValue(W.name("value"));
                    }
                    if (option != null && !option.isEmpty()) {
                        options.add(option);
                    }
                }
                if (options.isEmpty()) {
                    return null;
                }

                return new FormField(FormFieldKind.DROP_DOWN, name, null, null, options)
                        .withValue(shown != null && options.contains(shown) ? shown : null)
                        .withReadOnly(readOnly)
                        .withToolTip(alias)
                        .withFontSize(fontSize)
                        .withPlaceholder(placeholder);
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
        return null;
    }

    private static String safe(String name) {
        return NetChar.isNullOrWhiteSpace(name) ? null : name.replace('.', '_');
    }

    // A control without a tag still needs a name: the alias, then the id of the control.
    private static String fieldName(String tag, String alias, String id) {
        String name = safe(tag);
        if (name == null) {
            name = safe(alias);
        }
        return name != null ? name : "field" + (id != null ? id : "0");
    }

    private static double parseHalfPoints(String value) {
        Double half = NetFormat.tryParseDouble(value);
        return half != null ? half / 2 : 0;
    }

    private static String textOf(XElement content) {
        if (content == null) {
            return null;
        }

        StringBuilder builder = new StringBuilder();
        for (XElement node : content.descendants()) {
            if (node.name().equals(W.name("t"))) {
                builder.append(node.value());
            } else if (node.name().equals(W.name("br")) || (node.name().equals(W.name("p")) && node.previousNode() != null)) {
                builder.append('\n');
            }
        }
        return builder.toString();
    }
}
