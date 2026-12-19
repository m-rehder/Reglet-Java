package com.maganati.reglet.pdf;

import com.maganati.reglet.Color;
import com.maganati.reglet.FormField;
import com.maganati.reglet.FormFieldKind;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Writes the form fields of the model as AcroForm widgets with appearance streams (ADR-0024). */
final class PdfFormWriter {
    private static final double PADDING = 2;
    private static final double KAPPA = 0.5522847498;

    private static final class RadioGroup {
        final int object;
        final List<Integer> kids = new ArrayList<>();
        final List<String> values = new ArrayList<>();
        String selected;

        RadioGroup(int object) {
            this.object = object;
        }
    }

    private final PdfFileWriter file;
    private final PdfFontCatalog fonts;
    private final int resourcesObject;
    private final UnsupportedFeatureHandler handler;
    /** A field of a header or footer: its parent field object and its widgets, one per page. */
    private static final class BandField {
        final FormField field;
        final int object;
        final List<Integer> kids = new ArrayList<>();

        BandField(FormField field, int object) {
            this.field = field;
            this.object = object;
        }
    }

    private final Set<String> names = new HashSet<>();
    private final Map<FormField, BandField> band = new IdentityHashMap<>();
    /** The values of {@link #band} in the order they were added (C#: the dictionary's values, a shared field once per key). */
    private final List<BandField> bandOrder = new ArrayList<>();
    private final Set<FormField> bandSeen = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<String, BandField> bandNames = new HashMap<>();
    private final Map<String, RadioGroup> groups = new LinkedHashMap<>();
    private final List<Integer> fields = new ArrayList<>();
    private final boolean pdfA;

    PdfFormWriter(PdfFileWriter file, PdfFontCatalog fonts, int resourcesObject, UnsupportedFeatureHandler handler, boolean pdfA) {
        this.pdfA = pdfA;
        this.file = file;
        this.fonts = fonts;
        this.resourcesObject = resourcesObject;
        this.handler = handler;
    }

    List<Integer> fields() {
        return fields;
    }

    boolean pdfA() {
        return pdfA;
    }

    String defaultFontResource() {
        return pdfA ? fonts.font(null, false, false).resourceName() : "Helv";
    }

    boolean hasFields() {
        return !fields.isEmpty() || !groups.isEmpty();
    }

    /**
     * Writes the widget of a field placed at the rectangle (bottom left corner x/y) and returns its annotation object, or
     * null when the field is skipped (and reported); {@code structParent} is the key of its Form element (PDF/UA).
     */
    Integer writeWidget(FormField field, double x, double y, double width, double height, int pageObject, Integer structParent, boolean inBand) {
        // A field of a header or footer is drawn on every page: the same field again is one more widget of it.
        boolean again = inBand && !bandSeen.add(field);
        BandField bandField = null;
        if (field.kind() == FormFieldKind.RADIO_BUTTON) {
            if (field.exportValue() == null || field.exportValue().isEmpty()) {
                handler.report("PDF: the radio button '" + field.name() + "' has no export value and is skipped.");
                return null;
            }
            if (names.contains(field.name()) && !groups.containsKey(field.name())) {
                return duplicate(field);
            }
        } else if (inBand) {
            bandField = band.get(field);
            if (bandField == null) {
                // A field of the same name and kind in another header (a first page's own) is the same field: one more widget.
                BandField named = bandNames.get(field.name());
                if (named != null && named.field.kind() == field.kind()) {
                    bandField = named;
                } else {
                    if (!names.add(field.name())) {
                        return duplicate(field);
                    }
                    bandField = new BandField(field, file.reserveObject());
                    bandNames.put(field.name(), bandField);
                    fields.add(bandField.object);
                }
                band.put(field, bandField);
                bandOrder.add(bandField);
            }
        } else if (!names.add(field.name())) {
            return duplicate(field);
        }

        int widget = file.reserveObject();
        RadioGroup group = null;
        if (field.kind() == FormFieldKind.RADIO_BUTTON) {
            group = groups.get(field.name());
            if (group == null) {
                names.add(field.name());
                group = new RadioGroup(file.reserveObject());
                groups.put(field.name(), group);
            }
            if (group.values.contains(field.exportValue()) && !again) {
                handler.report("PDF: the radio button value '" + field.exportValue() + "' of '" + field.name() + "' is used twice; the second button is skipped.");
                return null;
            }
            if (!again) {
                group.values.add(field.exportValue());
            }
            group.kids.add(widget);
            if (field.checked() && group.selected == null) {
                group.selected = field.exportValue();
            }
        } else if (bandField != null) {
            bandField.kids.add(widget);
        } else {
            fields.add(widget);
        }

        String onName = field.kind() == FormFieldKind.RADIO_BUTTON ? PdfPageRenderer.pdfAnnotationName(field.exportValue()) : "Yes";
        int[] appearances = writeAppearances(field, width, height); // single (or -1), on, off
        double fontSize = field.fontSize() != null ? field.fontSize().points() : 10;
        RadioGroup radio = group;
        BandField parentField = bandField;
        boolean selected = field.kind() == FormFieldKind.RADIO_BUTTON ? field.checked() && field.exportValue().equals(radio.selected) : field.checked();
        file.writeObject(widget, tokens -> tokens.writeDictionary(dictionary -> {
            dictionary.writeName("Type");
            dictionary.writeName("Annot");
            dictionary.writeName("Subtype");
            dictionary.writeName("Widget");
            dictionary.writeName("Rect");
            dictionary.writeArray(rect -> {
                rect.writeNumber(x);
                rect.writeNumber(y);
                rect.writeNumber(x + width);
                rect.writeNumber(y + height);
            });
            dictionary.writeName("P");
            dictionary.writeReference(pageObject);
            if (structParent != null) {
                // Its Form element in the structure tree (PDF/UA).
                dictionary.writeName("StructParent");
                dictionary.writeInteger(structParent);
            }
            // Print flag: the widget belongs to the printed output (required for PDF/A).
            dictionary.writeName("F");
            dictionary.writeInteger(4);
            if (radio != null || parentField != null) {
                dictionary.writeName("Parent");
                dictionary.writeReference(radio != null ? radio.object : parentField.object);
            } else {
                writeFieldEntries(dictionary, field, fontSize, onName);
            }
            if (field.kind() == FormFieldKind.CHECK_BOX || field.kind() == FormFieldKind.RADIO_BUTTON) {
                dictionary.writeName("AS");
                dictionary.writeName(selected ? onName : "Off");
            }
            dictionary.writeName("MK");
            dictionary.writeDictionary(mk -> {
                mk.writeName("BC");
                mk.writeArray(color -> {
                    color.writeInteger(0);
                    color.writeInteger(0);
                    color.writeInteger(0);
                });
                mk.writeName("BG");
                mk.writeArray(color -> {
                    color.writeInteger(1);
                    color.writeInteger(1);
                    color.writeInteger(1);
                });
            });
            dictionary.writeName("AP");
            dictionary.writeDictionary(ap -> {
                ap.writeName("N");
                if (appearances[0] >= 0) {
                    ap.writeReference(appearances[0]);
                } else {
                    ap.writeDictionary(states -> {
                        states.writeName(onName);
                        states.writeReference(appearances[1]);
                        states.writeName("Off");
                        states.writeReference(appearances[2]);
                    });
                }
            });
        }));
        return widget;
    }

    /** Writes the parent fields of the radio groups and of the fields of headers and footers; call once after the last page. */
    void complete() {
        // As C#, a field shared by two headers is written once per header field (the later copy wins in the xref).
        for (BandField parent : bandOrder) {
            FormField field = parent.field;
            file.writeObject(parent.object, tokens -> tokens.writeDictionary(dictionary -> {
                writeFieldEntries(dictionary, field, field.fontSize() != null ? field.fontSize().points() : 10, "Yes");
                dictionary.writeName("Kids");
                dictionary.writeArray(kids -> parent.kids.forEach(kids::writeReference));
            }));
        }
        band.clear();
        bandOrder.clear();
        groups.forEach((name, group) -> {
            file.writeObject(group.object, tokens -> tokens.writeDictionary(dictionary -> {
                dictionary.writeName("FT");
                dictionary.writeName("Btn");
                dictionary.writeName("Ff");
                // Radio (bit 16) and NoToggleToOff (bit 15).
                dictionary.writeInteger(32768 + 16384);
                dictionary.writeName("T");
                dictionary.writeLiteralString(name);
                dictionary.writeName("V");
                dictionary.writeName(group.selected != null ? PdfPageRenderer.pdfAnnotationName(group.selected) : "Off");
                dictionary.writeName("Kids");
                dictionary.writeArray(kids -> group.kids.forEach(kids::writeReference));
            }));
            fields.add(group.object);
        });
        groups.clear();
    }

    private Integer duplicate(FormField field) {
        handler.report("PDF: the field name '" + field.name() + "' is used twice; the second field is skipped.");
        return null;
    }

    private void writeFieldEntries(PdfTokenWriter dictionary, FormField field, double fontSize, String onName) {
        dictionary.writeName("FT");
        dictionary.writeName(switch (field.kind()) {
            case TEXT -> "Tx";
            case DROP_DOWN -> "Ch";
            default -> "Btn";
        });
        dictionary.writeName("T");
        dictionary.writeLiteralString(field.name());
        if (field.toolTip() != null && !field.toolTip().isEmpty()) {
            dictionary.writeName("TU");
            dictionary.writeLiteralString(field.toolTip());
        }
        // Read-only (bit 1), required (bit 2); multiline (bit 13), combo (bit 18).
        int flags = (field.readOnly() ? 1 : 0) | (field.required() ? 2 : 0) | (field.kind() == FormFieldKind.TEXT && field.multiline() ? 1 << 12 : 0)
                | (field.kind() == FormFieldKind.DROP_DOWN ? 1 << 17 : 0);
        if (flags != 0) {
            dictionary.writeName("Ff");
            dictionary.writeInteger(flags);
        }
        switch (field.kind()) {
            case TEXT -> {
                if (field.value() != null && !field.value().isEmpty()) {
                    dictionary.writeName("V");
                    dictionary.writeLiteralString(field.value());
                }
                if (field.maxLength() != null) {
                    dictionary.writeName("MaxLen");
                    dictionary.writeInteger(field.maxLength());
                }
            }
            case DROP_DOWN -> {
                dictionary.writeName("Opt");
                dictionary.writeArray(options -> field.options().forEach(options::writeLiteralString));
                if (field.value() != null) {
                    dictionary.writeName("V");
                    dictionary.writeLiteralString(field.value());
                }
            }
            default -> {
                dictionary.writeName("V");
                dictionary.writeName(field.checked() ? onName : "Off");
            }
        }
        if (field.kind() == FormFieldKind.TEXT || field.kind() == FormFieldKind.DROP_DOWN) {
            dictionary.writeName("DA");
            dictionary.writeLiteralString("0 g /" + defaultFontResource() + " " + NetFormat.fixed(fontSize, 2) + " Tf");
        }
    }

    private int[] writeAppearances(FormField field, double width, double height) {
        if (field.kind() == FormFieldKind.CHECK_BOX || field.kind() == FormFieldKind.RADIO_BUTTON) {
            int on = writeForm(button(field, width, height, true), width, height);
            int off = writeForm(button(field, width, height, false), width, height);
            return new int[] {-1, on, off};
        }
        return new int[] {writeForm(textAppearance(field, width, height), width, height), 0, 0};
    }

    private static byte[] button(FormField field, double width, double height, boolean on) {
        PdfContentWriter content = new PdfContentWriter();
        content.fillRectangle(0, 0, width, height, Color.WHITE);
        Color black = Color.BLACK;
        if (field.kind() == FormFieldKind.RADIO_BUTTON) {
            double cx = width / 2;
            double cy = height / 2;
            double r = Math.min(width, height) / 2 - 0.5;
            circle(content, cx, cy, r);
            content.saveState().setStrokeColor(black).setLineWidth(1).stroke().restoreState();
            if (on) {
                content.saveState().setFillColor(black);
                circle(content, cx, cy, r * 0.5);
                content.fill().restoreState();
            }
        } else {
            content.strokeRectangle(0.5, 0.5, Math.max(0, width - 1), Math.max(0, height - 1), black, 1);
            if (on) {
                content.saveState().setStrokeColor(black).setLineWidth(Math.max(1, Math.min(width, height) / 8));
                content.moveTo(width * 0.22, height * 0.5).lineTo(width * 0.42, height * 0.25).lineTo(width * 0.78, height * 0.75).stroke().restoreState();
            }
        }
        return content.toArray();
    }

    private static void circle(PdfContentWriter content, double cx, double cy, double r) {
        double k = r * KAPPA;
        content.moveTo(cx + r, cy).curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r).curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
                .curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r).curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy).closePath();
    }

    private byte[] textAppearance(FormField field, double width, double height) {
        PdfContentWriter content = new PdfContentWriter();
        content.fillRectangle(0, 0, width, height, Color.WHITE);
        content.strokeRectangle(0.5, 0.5, Math.max(0, width - 1), Math.max(0, height - 1), Color.BLACK, 1);
        double fontSize = field.fontSize() != null ? field.fontSize().points() : 10;
        PdfFontHandle font = fonts.font(null, false, false);
        String text = field.value() != null ? field.value() : "";
        if (!text.isEmpty() && !font.canEncode(text)) {
            handler.report("PDF: the value of the field '" + field.name() + "' has characters the font cannot show; the field is drawn empty.");
            text = "";
        }
        // An empty field shows its placeholder in grey, as Word prints it; the value stays empty.
        Color color = Color.BLACK;
        if (text.isEmpty() && field.placeholder() != null && !field.placeholder().isEmpty() && font.canEncode(field.placeholder())) {
            text = field.placeholder();
            color = Color.fromRgb(128, 128, 128);
        }
        content.saveState().rectangle(1, 1, Math.max(0, width - 2), Math.max(0, height - 2)).clip().endPath();
        double line = font.metrics().lineHeightEm() * fontSize;
        // One line sits in the middle of the box, several lines start at the top.
        double y = field.kind() == FormFieldKind.TEXT && field.multiline() ? height - PADDING - font.metrics().ascentEm() * fontSize
                : (height - fontSize) / 2 + fontSize * 0.2;
        for (String part : text.split("\n", -1)) {
            PdfPageRenderer.writeLineTo(content, font, PdfPageRenderer.trimEndCarriageReturns(part), fontSize, color, PADDING + 1, y, 0, 100, null);
            y -= line;
        }
        content.restoreState();
        if (field.kind() == FormFieldKind.DROP_DOWN) {
            // The arrow of a combo box.
            double side = Math.min(height - 6, 8);
            double ax = width - side - 4;
            double ay = (height - side / 2) / 2;
            content.saveState().setFillColor(Color.BLACK).moveTo(ax, ay + side / 2).lineTo(ax + side, ay + side / 2).lineTo(ax + side / 2, ay).closePath().fill()
                    .restoreState();
        }
        return content.toArray();
    }

    private int writeForm(byte[] content, double width, double height) {
        int form = file.reserveObject();
        file.writeStreamObject(form, content, "/Type /XObject /Subtype /Form /BBox [0 0 " + NetFormat.fixed(width, 3) + " " + NetFormat.fixed(height, 3)
                + "] /Resources " + resourcesObject + " 0 R");
        return form;
    }
}
