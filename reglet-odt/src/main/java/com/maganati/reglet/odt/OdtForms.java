package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.FormField;
import com.maganati.reglet.FormFieldKind;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.ShapeGroup;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link FormField} as ODF form controls (ADR-0024): the controls live in one {@code form:form} in
 * {@code office:forms}, a {@code draw:control} in a paragraph places each one. Text, text area, check box, list box
 * (drop-down) and radio button map directly; the buttons of a radio group share the control name.
 */
final class OdtForms {
    private static final String FORM_NAMESPACE = OdtNamespaces.FORM;
    private static final XNamespace FORM = XNamespace.get(OdtNamespaces.FORM);
    private static final XNamespace DRAW = XNamespace.get(OdtNamespaces.DRAW);
    private static final XNamespace SVG = XNamespace.get(OdtNamespaces.SVG);
    private static final XNamespace TEXT = XNamespace.get(OdtNamespaces.TEXT);
    private static final XName OFFICE_FORMS = XName.of(OdtNamespaces.OFFICE, "forms");

    private OdtForms() {}

    /** The form fields of the body in document order (also in tables, lists and text boxes), with their control ids. */
    static Map<FormField, String> collect(PortableDocument document) {
        Map<FormField, String> ids = new LinkedHashMap<>();
        for (Section section : document.sections()) {
            collect(section.blocks(), ids);
        }
        return ids;
    }

    private static void collect(List<Block> blocks, Map<FormField, String> ids) {
        for (Block block : blocks) {
            if (block instanceof FormField field) {
                ids.put(field, "control" + (ids.size() + 1));
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        collect(cell.blocks(), ids);
                    }
                }
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    collect(item.blocks(), ids);
                }
            } else if (block instanceof DrawingShape shape && shape.content() != null) {
                collect(shape.content(), ids);
            } else if (block instanceof ShapeGroup diagram) {
                collect(OdtDiagrams.content(diagram), ids);
            }
        }
    }

    /** Writes {@code office:forms} with every control; nothing when there is none. */
    static void writeForms(XmlWriter writer, Map<FormField, String> ids, InvalidXmlCharacterBehavior xmlBehavior) {
        if (ids.isEmpty()) {
            return;
        }

        writer.writeStartElement("office", "forms", OdtNamespaces.OFFICE);
        writer.writeAttributeString("form", "automatic-focus", FORM_NAMESPACE, "false");
        writer.writeAttributeString("form", "apply-design-mode", FORM_NAMESPACE, "false");
        writer.writeStartElement("form", "form", FORM_NAMESPACE);
        writer.writeAttributeString("form", "name", FORM_NAMESPACE, "Form");
        ids.forEach((field, id) -> writeControl(writer, field, id, xmlBehavior));
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeControl(XmlWriter writer, FormField field, String id, InvalidXmlCharacterBehavior xmlBehavior) {
        String element = switch (field.kind()) {
            case TEXT -> field.multiline() ? "textarea" : "text";
            case CHECK_BOX -> "checkbox";
            case DROP_DOWN -> "listbox";
            default -> "radio";
        };
        writer.writeStartElement("form", element, FORM_NAMESPACE);
        writer.writeAttributeString("form", "name", FORM_NAMESPACE, XmlText.clean(field.name(), xmlBehavior));
        // No form:control-implementation: LibreOffice drops every control that carries it (checked 2026-11-17).
        writer.writeAttributeString("xml", "id", null, id);
        writer.writeAttributeString("form", "id", FORM_NAMESPACE, id);
        if (field.toolTip() != null && !field.toolTip().isEmpty()) {
            writer.writeAttributeString("form", "title", FORM_NAMESPACE, XmlText.clean(field.toolTip(), xmlBehavior));
        }

        if (field.readOnly()) {
            writer.writeAttributeString("form", "readonly", FORM_NAMESPACE, "true");
        }

        switch (field.kind()) {
            case TEXT -> {
                if (field.maxLength() != null) {
                    writer.writeAttributeString("form", "max-length", FORM_NAMESPACE, Integer.toString(field.maxLength()));
                }

                if (field.multiline()) {
                    // LibreOffice reads form:textarea as a single-line field unless the control says MultiLine, and then
                    // exports it to PDF without the multi-line flag (checked 2026-12-03).
                    writer.writeStartElement("form", "properties", FORM_NAMESPACE);
                    writer.writeStartElement("form", "property", FORM_NAMESPACE);
                    writer.writeAttributeString("form", "property-name", FORM_NAMESPACE, "MultiLine");
                    writer.writeAttributeString("office", "value-type", OdtNamespaces.OFFICE, "boolean");
                    writer.writeAttributeString("office", "boolean-value", OdtNamespaces.OFFICE, "true");
                    writer.writeEndElement();
                    writer.writeEndElement();
                    for (String line : XmlText.clean(field.value() != null ? field.value() : "", xmlBehavior).split("\n", -1)) {
                        writer.writeElementString("text", "p", OdtNamespaces.TEXT, trimEndCarriageReturns(line));
                    }
                } else if (field.value() != null && !field.value().isEmpty()) {
                    writer.writeAttributeString("form", "current-value", FORM_NAMESPACE, XmlText.clean(field.value(), xmlBehavior));
                    writer.writeAttributeString("form", "value", FORM_NAMESPACE, XmlText.clean(field.value(), xmlBehavior));
                }
            }
            case CHECK_BOX -> {
                writer.writeAttributeString("form", "current-state", FORM_NAMESPACE, field.checked() ? "checked" : "unchecked");
                writer.writeAttributeString("form", "value", FORM_NAMESPACE, "on");
            }
            case DROP_DOWN -> {
                writer.writeAttributeString("form", "dropdown", FORM_NAMESPACE, "true");
                for (String option : field.options()) {
                    writer.writeStartElement("form", "option", FORM_NAMESPACE);
                    writer.writeAttributeString("form", "value", FORM_NAMESPACE, XmlText.clean(option, xmlBehavior));
                    writer.writeAttributeString("form", "label", FORM_NAMESPACE, XmlText.clean(option, xmlBehavior));
                    if (option.equals(field.value())) {
                        writer.writeAttributeString("form", "current-selected", FORM_NAMESPACE, "true");
                    }
                    writer.writeEndElement();
                }
            }
            default -> {
                writer.writeAttributeString("form", "value", FORM_NAMESPACE,
                        XmlText.clean(field.exportValue() != null ? field.exportValue() : "", xmlBehavior));
                writer.writeAttributeString("form", "current-selected", FORM_NAMESPACE, field.checked() ? "true" : "false");
            }
        }

        writer.writeEndElement();
    }

    private static String trimEndCarriageReturns(String line) {
        int end = line.length();
        while (end > 0 && line.charAt(end - 1) == '\r') {
            end--;
        }
        return line.substring(0, end);
    }

    /** The paragraph that places the control. */
    static void writePlacement(XmlWriter writer, FormField field, String id, String paragraphStyle) {
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        if (paragraphStyle != null) {
            writer.writeAttributeString("text", "style-name", OdtNamespaces.TEXT, paragraphStyle);
        }

        writer.writeStartElement("draw", "control", OdtNamespaces.DRAW);
        writer.writeAttributeString("text", "anchor-type", OdtNamespaces.TEXT, "as-char");
        writer.writeAttributeString("svg", "width", OdtNamespaces.SVG, centimeters(field.width().points()));
        writer.writeAttributeString("svg", "height", OdtNamespaces.SVG, centimeters(field.height().points()));
        writer.writeAttributeString("draw", "control", OdtNamespaces.DRAW, id);
        writer.writeEndElement();
        writer.writeEndElement();
    }

    /** A control as a member of a group (a positioned area, ADR-0051), placed by its offset in the group. */
    static void writeGroupMember(XmlWriter writer, String id, double x, double y, double width, double height) {
        writer.writeStartElement("draw", "control", OdtNamespaces.DRAW);
        writer.writeAttributeString("svg", "width", OdtNamespaces.SVG, centimeters(width));
        writer.writeAttributeString("svg", "height", OdtNamespaces.SVG, centimeters(height));
        writer.writeAttributeString("svg", "x", OdtNamespaces.SVG, centimeters(x));
        writer.writeAttributeString("svg", "y", OdtNamespaces.SVG, centimeters(y));
        writer.writeAttributeString("draw", "control", OdtNamespaces.DRAW, id);
        writer.writeEndElement();
    }

    private static String centimeters(double points) {
        return NetFormat.fixed(points * 2.54 / 72, 3) + "cm";
    }

    private static boolean multiLineProperty(XElement control) {
        for (XElement properties : control.elements(FORM.name("properties"))) {
            for (XElement property : properties.elements(FORM.name("property"))) {
                if ("MultiLine".equals(property.attributeValue(FORM.name("property-name")))
                        && "true".equals(property.attributeValue(XName.of(OdtNamespaces.OFFICE, "boolean-value")))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The controls of {@code office:forms} by their id ({@code form:id} or {@code xml:id}). */
    static Map<String, XElement> readControls(XElement content) {
        Map<String, XElement> controls = new HashMap<>();
        for (XElement forms : content.descendants(OFFICE_FORMS)) {
            for (XElement form : forms.elements(FORM.name("form"))) {
                for (XElement control : form.elements()) {
                    String id = control.attributeValue(FORM.name("id"));
                    if (id == null) {
                        id = control.attributeValue(XNamespace.XML.name("id"));
                    }
                    if (id != null) {
                        controls.put(id, control);
                    }
                }
            }
        }
        return controls;
    }

    /**
     * Maps the control a {@code draw:control} refers to; null for a control kind the model does not have (button,
     * password, formatted field ...) or data that cannot form a field.
     */
    static FormField toField(XElement placement, Map<String, XElement> controls) {
        String id = placement.attributeValue(DRAW.name("control"));
        XElement control = id != null ? controls.get(id) : null;
        if (control == null) {
            return null;
        }

        String name = control.attributeValue(FORM.name("name"));
        if (NetChar.isNullOrWhiteSpace(name)) {
            name = id;
        }

        name = name.replace('.', '_');
        Length width = parse(placement.attributeValue(SVG.name("width")));
        Length height = parse(placement.attributeValue(SVG.name("height")));
        boolean readOnly = "true".equals(control.attributeValue(FORM.name("readonly")));
        String toolTip = control.attributeValue(FORM.name("title"));
        Integer max = OdtComments.parseCount(control.attributeValue(FORM.name("max-length")));
        Integer maxLength = max != null && max > 0 ? max : null;
        try {
            switch (control.name().localName()) {
                case "text": {
                    String value = control.attributeValue(FORM.name("current-value"));
                    if (value == null) {
                        value = control.attributeValue(FORM.name("value"));
                    }
                    return new FormField(FormFieldKind.TEXT, name, width, height, null)
                            .withValue(value == null || value.isEmpty() ? null : value)
                            // LibreOffice saves a multi-line text as form:text with the MultiLine property (or line breaks in the value).
                            .withMultiline(value != null && value.indexOf('\n') >= 0 || multiLineProperty(control))
                            .withMaxLength(maxLength).withReadOnly(readOnly).withToolTip(toolTip);
                }
                case "textarea": {
                    List<String> lines = new ArrayList<>();
                    for (XElement paragraph : control.elements(TEXT.name("p"))) {
                        lines.add(paragraph.value());
                    }
                    String value = String.join("\n", lines);
                    return new FormField(FormFieldKind.TEXT, name, width, height, null)
                            .withMultiline(true).withValue(value.isEmpty() ? null : value)
                            .withMaxLength(maxLength).withReadOnly(readOnly).withToolTip(toolTip);
                }
                case "checkbox":
                    return new FormField(FormFieldKind.CHECK_BOX, name, width, height, null)
                            .withChecked("checked".equals(control.attributeValue(FORM.name("current-state"))))
                            .withReadOnly(readOnly).withToolTip(toolTip);
                case "radio": {
                    String exportValue = control.attributeValue(FORM.name("value"));
                    return new FormField(FormFieldKind.RADIO_BUTTON, name, width, height, null)
                            .withExportValue(exportValue != null ? exportValue : "on")
                            .withChecked("true".equals(control.attributeValue(FORM.name("current-selected"))))
                            .withReadOnly(readOnly).withToolTip(toolTip);
                }
                case "listbox":
                case "combobox": {
                    List<String> options = new ArrayList<>();
                    XElement selected = null;
                    for (XElement option : control.elements(FORM.name("option"))) {
                        String label = option.attributeValue(FORM.name("label"));
                        if (label == null) {
                            label = option.attributeValue(FORM.name("value"));
                        }
                        if (label == null) {
                            label = option.value();
                        }
                        if (!label.isEmpty()) {
                            options.add(label);
                        }
                        if (selected == null && "true".equals(option.attributeValue(FORM.name("current-selected")))) {
                            selected = option;
                        }
                    }
                    String value;
                    if (selected == null) {
                        value = control.attributeValue(FORM.name("current-value"));
                    } else {
                        value = selected.attributeValue(FORM.name("label"));
                        if (value == null) {
                            value = selected.attributeValue(FORM.name("value"));
                        }
                    }
                    return options.isEmpty() ? null
                            : new FormField(FormFieldKind.DROP_DOWN, name, width, height, options)
                                    .withValue(value != null && options.contains(value) ? value : null)
                                    .withReadOnly(readOnly).withToolTip(toolTip);
                }
                default:
                    return null;
            }
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    // Lengths of draw:control: centimeters, millimeters, inches or points; anything else keeps the default size.
    private static Length parse(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }

        String[] suffixes = {"cm", "mm", "in", "pt"};
        double[] factors = {72 / 2.54, 72 / 25.4, 72, 1};
        for (int index = 0; index < suffixes.length; index++) {
            if (text.endsWith(suffixes[index])) {
                Double value = NetFormat.tryParseDouble(text.substring(0, text.length() - suffixes[index].length()));
                if (value != null && value > 0) {
                    return Length.fromPoints(value * factors[index]);
                }
            }
        }
        return null;
    }
}
