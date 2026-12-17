package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontEmbeddingPermission;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.fonts.FontMatch;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfBoolean;
import com.maganati.reglet.pdf.internal.PdfDecryptor;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfInteger;
import com.maganati.reglet.pdf.internal.PdfName;
import com.maganati.reglet.pdf.internal.PdfPages;
import com.maganati.reglet.pdf.internal.PdfReference;
import com.maganati.reglet.pdf.internal.PdfStandardFontMetrics;
import com.maganati.reglet.pdf.internal.PdfString;
import com.maganati.reglet.pdf.internal.PdfTextString;
import com.maganati.reglet.pdf.internal.PdfValue;
import com.maganati.reglet.pdf.internal.PdfWinAnsi;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/** Fills and flattens the fields of an existing PDF as an incremental update (ADR-0052). */
final class PdfFormEditor {
    private static final String FONT_RESOURCE = "Helv";
    private static final PdfStandardFontMetrics HELVETICA = new PdfStandardFontMetrics("Helvetica");

    /** The written file and the warnings. */
    record Result(byte[] bytes, List<String> warnings) {}

    private final PdfFormFillOptions options;
    private final byte[] original;
    private final PdfFile file;
    private final List<String> warnings;
    private final PdfAcroFormTree tree;
    private final PdfIncrementalUpdate update;
    private final Map<Integer, Map<String, PdfValue>> changes = new LinkedHashMap<>();
    private Integer font;
    private NetDictionary<String, PdfValue> inlineForm;

    /** The bounding boxes of the appearances this update writes (they are not in the file yet). */
    private final Map<Integer, double[]> ownForms = new HashMap<>();

    /** The fonts embedded for values outside WinAnsi, written with their used glyphs at the end (in the order of first use). */
    private final List<PdfEmbeddedFont> embedded = new ArrayList<>();
    private final Set<FontFace> restricted = Collections.newSetFromMap(new IdentityHashMap<>());

    private final boolean flatten;

    private PdfFormEditor(byte[] bytes, List<String> warnings, PdfFormFillOptions options, boolean flatten) {
        this.flatten = flatten;
        this.options = options;
        original = bytes;
        file = PdfFile.load(bytes, options.password());

        // An encrypted file opened with the user password keeps its permissions (/P, ISO 32000-1 table 22): filling needs
        // bit 6 (annotations and forms) or 9 (fill forms), flattening bit 4 (change the contents). The owner may do all.
        if (file.isEncrypted() && file.encryptor() instanceof PdfDecryptor user && !user.owner()) {
            boolean allowed = flatten ? (user.permissions() & (1 << 3)) != 0 : (user.permissions() & ((1 << 5) | (1 << 8))) != 0;
            if (!allowed) {
                throw new DocumentValidationException(flatten
                        ? "PDF: the form does not allow changing its contents (its permissions); open it with the owner password to flatten it."
                        : "PDF: the form does not allow filling its fields (its permissions); open it with the owner password to fill it.");
            }
        }

        this.warnings = warnings;
        tree = PdfAcroFormTree.load(file, warnings);
        if (tree.acroForm() == null) {
            throw new DocumentValidationException("PDF: the file has no form (no /AcroForm in the catalog).");
        }
        update = new PdfIncrementalUpdate(file, bytes);
    }

    static Result fill(byte[] bytes, Map<String, String> values, PdfFormFillOptions options) {
        List<String> warnings = new ArrayList<>();
        PdfFormEditor editor = new PdfFormEditor(bytes, warnings, options, false);
        String family = options.fontFamily();
        if (family != null && (options.fonts() == null || !options.fonts().contains(family))) {
            warnings.add("PDF: the font family \"" + family + "\" is not in the fonts of the options; values are drawn without it.");
        }

        // Fields of one name are one field to the form's user (ISO 32000-1, 12.7.3.2): each gets the value.
        Map<String, List<PdfAcroFormTree.Field>> fields = new HashMap<>();
        for (PdfAcroFormTree.Field field : editor.tree.fields()) {
            fields.computeIfAbsent(field.name, name -> new ArrayList<>()).add(field);
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            List<PdfAcroFormTree.Field> named = fields.get(entry.getKey());
            if (named == null) {
                warnings.add("PDF: no field is named \"" + entry.getKey() + "\"; its value is not filled.");
                continue;
            }
            for (PdfAcroFormTree.Field field : named) {
                editor.fillField(field, entry.getValue());
            }
        }

        editor.dropXfa();
        return new Result(editor.complete(), warnings);
    }

    static Result flatten(byte[] bytes, Set<String> names, PdfFormFillOptions options) {
        List<String> warnings = new ArrayList<>();
        PdfFormEditor editor = new PdfFormEditor(bytes, warnings, options, true);
        // A signature stays: flattening it would remove the signature from the file. Named, it is reported and kept.
        List<PdfAcroFormTree.Field> chosen = new ArrayList<>();
        for (PdfAcroFormTree.Field field : editor.tree.fields()) {
            if ((names == null || names.contains(field.name)) && field.kind() != PdfFormFieldKind.SIGNATURE) {
                chosen.add(field);
            }
        }
        for (PdfAcroFormTree.Field field : editor.tree.fields()) {
            if (field.kind() == PdfFormFieldKind.SIGNATURE && names != null && names.contains(field.name)) {
                warnings.add("PDF: the field \"" + field.name + "\" is a signature; it is not flattened, so the signature stays.");
            }
        }
        if (names != null) {
            for (String name : names) {
                if (editor.tree.fields().stream().noneMatch(field -> field.name.equals(name))) {
                    warnings.add("PDF: no field is named \"" + name + "\"; nothing is flattened for it.");
                }
            }
        }

        editor.flattenFields(chosen);
        return new Result(editor.complete(), warnings);
    }

    // --- Filling ---------------------------------------------------------------------------------------------------

    private void fillField(PdfAcroFormTree.Field field, String value) {
        switch (field.kind()) {
            case PUSH_BUTTON, SIGNATURE -> {
                warnings.add("PDF: the field \"" + field.name + "\" is a " + (field.kind() == PdfFormFieldKind.SIGNATURE ? "signature" : "push button")
                        + "; it takes no value.");
                return;
            }
            case CHECK_BOX -> {
                fillCheckBox(field, value);
                return;
            }
            case RADIO_BUTTON -> {
                fillRadio(field, value);
                return;
            }
            case LIST_BOX -> {
                fillList(field, value);
                return;
            }
            default -> {
            }
        }

        String shown = value;
        if (field.kind() == PdfFormFieldKind.COMBO_BOX) {
            List<PdfFormOption> choices = field.choiceOptions(file);
            int index = indexOf(choices, value, true);
            index = index >= 0 ? index : indexOf(choices, value, false);
            PdfFormOption match = index >= 0 ? choices.get(index) : null;
            if (match == null && !field.editable()) {
                warnings.add("PDF: \"" + value + "\" is not an option of the field \"" + field.name + "\"; it is not filled.");
                return;
            }
            value = match != null ? match.exportValue() : value;
            shown = match != null ? match.text() : value;
        }

        if (field.kind() == PdfFormFieldKind.TEXT && field.maxLength != null && value.length() > field.maxLength) {
            warnings.add("PDF: the value of the field \"" + field.name + "\" is longer than its " + field.maxLength + " characters; it is not filled.");
            return;
        }

        FontFace face = faceFor(shown, field.name);
        if (face == null && !PdfWinAnsi.canEncode(shown)) {
            warnings.add("PDF: the value of the field \"" + field.name
                    + "\" has characters Helvetica (WinAnsi) cannot show and no font of the options has them all; it is not filled.");
            return;
        }

        if (!revisable(field)) {
            return;
        }

        change(field.number, "V", new PdfString(PdfTextString.encode(value)));
        if ((field.flags & (1 << 25)) != 0) {
            // A rich text field: its rich value would show the old text in viewers that read it; the plain value wins.
            change(field.number, "RV", null);
        }

        for (PdfAcroFormTree.Widget widget : field.widgets) {
            int appearance = writeTextAppearance(field, widget, shown, face, null);
            change(widget.number(), "AP", normal(appearance));
        }
    }

    private static PdfDictionary normal(int appearance) {
        Map<String, PdfValue> entries = new LinkedHashMap<>();
        entries.put("N", new PdfReference(appearance));
        return new PdfDictionary(entries);
    }

    /**
     * A list box: one entry, or with the multiple-selection flag several separated by line breaks; the value is the
     * export value (an array for several), {@code /I} the indexes, and the appearance shows all entries with the chosen
     * ones highlighted.
     */
    private void fillList(PdfAcroFormTree.Field field, String value) {
        List<PdfFormOption> choices = field.choiceOptions(file);
        boolean multiple = (field.flags & (1 << 21)) != 0;
        Set<String> distinct = new LinkedHashSet<>();
        for (String entry : value.split("\n", -1)) {
            String trimmed = NetText.trim(entry, '\r');
            if (!trimmed.isEmpty()) {
                distinct.add(trimmed);
            }
        }
        List<String> wanted = new ArrayList<>(distinct);
        if (wanted.size() > 1 && !multiple) {
            warnings.add("PDF: the list box \"" + field.name + "\" takes one entry; it is not filled.");
            return;
        }

        List<Integer> chosen = new ArrayList<>();
        for (String entry : wanted) {
            int index = indexOf(choices, entry, true);
            index = index >= 0 ? index : indexOf(choices, entry, false);
            if (index < 0) {
                warnings.add("PDF: \"" + entry + "\" is not an option of the field \"" + field.name + "\"; it is not filled.");
                return;
            }
            chosen.add(index);
        }

        Collections.sort(chosen);
        String texts = String.join("\n", choices.stream().map(PdfFormOption::text).toList());
        FontFace face = faceFor(texts, field.name);
        if (face == null && !PdfWinAnsi.canEncode(texts)) {
            warnings.add("PDF: the entries of the list box \"" + field.name
                    + "\" have characters Helvetica (WinAnsi) cannot show and no font of the options has them all; it is not filled.");
            return;
        }

        if (!revisable(field)) {
            return;
        }

        List<PdfValue> exports = new ArrayList<>();
        List<PdfValue> indexes = new ArrayList<>();
        Set<String> selected = new HashSet<>();
        for (int index : chosen) {
            exports.add(new PdfString(PdfTextString.encode(choices.get(index).exportValue())));
            indexes.add(new PdfInteger(index));
            selected.add(choices.get(index).text());
        }
        change(field.number, "V", chosen.isEmpty() ? null : chosen.size() == 1 ? exports.get(0) : new PdfArray(exports));
        change(field.number, "I", chosen.isEmpty() ? null : new PdfArray(indexes));
        for (PdfAcroFormTree.Widget widget : field.widgets) {
            change(widget.number(), "AP", normal(writeTextAppearance(field, widget, "", face, selected)));
        }
    }

    private static int indexOf(List<PdfFormOption> choices, String entry, boolean export) {
        for (int index = 0; index < choices.size(); index++) {
            if ((export ? choices.get(index).exportValue() : choices.get(index).text()).equals(entry)) {
                return index;
            }
        }
        return -1;
    }

    private void fillCheckBox(PdfAcroFormTree.Field field, String value) {
        List<String> states = new ArrayList<>();
        for (PdfAcroFormTree.Widget widget : field.widgets) {
            String state = PdfAcroFormTree.Field.onState(file, widget);
            if (state != null) {
                states.add(state);
            }
        }
        String lower = NetText.trim(value).toLowerCase(Locale.ROOT);
        // A state of the box first: boxes with the states "0" and "1" exist, and "1" then means that state.
        String on = states.contains(value) ? value
                : Set.of("true", "1", "yes", "on", "x").contains(lower) && !states.isEmpty() ? states.get(0) : null;
        if (on == null && !(lower.equals("false") || lower.equals("0") || lower.equals("no") || lower.equals("off") || lower.isEmpty())) {
            warnings.add("PDF: \"" + value + "\" is no state of the check box \"" + field.name + "\" (true, false or " + String.join(", ", states)
                    + "); it is not filled.");
            return;
        }

        setButtons(field, on);
    }

    private void fillRadio(PdfAcroFormTree.Field field, String value) {
        // With /Opt the states are numbers and the options their export values.
        List<PdfFormOption> choices = field.choiceOptions(file);
        List<String> states = new ArrayList<>();
        for (PdfAcroFormTree.Widget widget : field.widgets) {
            states.add(PdfAcroFormTree.Field.onState(file, widget));
        }
        String on = states.contains(value) ? value : null;
        int index = indexOf(choices, value, true);
        if (on == null && index >= 0 && index < states.size()) {
            on = states.get(index);
        }

        String trimmed = NetText.trim(value);
        if (on == null && !trimmed.isEmpty() && !trimmed.equalsIgnoreCase("off")) {
            warnings.add("PDF: \"" + value + "\" is no button of the radio group \"" + field.name + "\" ("
                    + String.join(", ", states.stream().filter(state -> state != null).toList()) + "); it is not filled.");
            return;
        }

        setButtons(field, on);
    }

    /** Sets the field's value to a state and each widget to that state when it has it, else to Off. */
    private void setButtons(PdfAcroFormTree.Field field, String on) {
        if (!revisable(field)) {
            return;
        }

        change(field.number, "V", new PdfName(on != null ? on : "Off"));
        for (PdfAcroFormTree.Widget widget : field.widgets) {
            change(widget.number(), "AS", new PdfName(on != null && on.equals(PdfAcroFormTree.Field.onState(file, widget)) ? on : "Off"));
        }
    }

    /** Whether the field and its widgets are objects of their own, which an update can revise. */
    private boolean revisable(PdfAcroFormTree.Field field) {
        if (field.number != null && field.widgets.stream().allMatch(widget -> widget.number() != null)) {
            return true;
        }

        warnings.add("PDF: the field \"" + field.name + "\" or one of its widgets is not an object of its own and cannot be revised; it is not filled.");
        return false;
    }

    /**
     * The font that draws a value: the family of the options when one is set, else none (Helvetica) for a value WinAnsi
     * can show, else the first embeddable font of the options that has all its characters.
     */
    private FontFace faceFor(String text, String field) {
        FontCollection fonts = options.fonts();
        if (fonts == null) {
            return null;
        }

        String family = options.fontFamily();
        if (family != null && fonts.contains(family)) {
            FontFace chosen = covering(fonts.faces(family), text);
            if (chosen != null) {
                return chosen;
            }
            warnings.add("PDF: the font family \"" + family + "\" lacks characters of the value of the field \"" + field + "\"; it is drawn in another font.");
        }

        if (PdfWinAnsi.canEncode(text)) {
            return null;
        }

        List<FontFace> candidates = new ArrayList<>();
        FontMatch match = fonts.match(null, false, false);
        if (match != null) {
            candidates.add(match.face());
        }
        for (String name : fonts.families()) {
            candidates.addAll(fonts.faces(name));
        }
        return covering(candidates, text);
    }

    /** The first embeddable face that has every character of the text (line breaks aside). */
    private FontFace covering(List<FontFace> candidates, String text) {
        Set<FontFace> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        int[] codePoints = TextShaper.codePoints(text);
        for (FontFace face : candidates) {
            if (!seen.add(face)) {
                continue;
            }
            if (face.embedding() == FontEmbeddingPermission.RESTRICTED) {
                if (restricted.add(face)) {
                    warnings.add("PDF: the font '" + face.postScriptName() + "' does not permit embedding according to its license (OS/2 fsType) and is not used.");
                }
                continue;
            }

            boolean all = true;
            for (int codePoint : codePoints) {
                if (codePoint != '\n' && codePoint != '\r' && face.font().glyphId(codePoint) == 0) {
                    all = false;
                    break;
                }
            }
            if (all) {
                return face;
            }
        }
        return null;
    }

    /** The embedded font for a face; its objects are reserved now and written with the used glyphs at the end. */
    private PdfEmbeddedFont embedded(FontFace face) {
        for (PdfEmbeddedFont existing : embedded) {
            if (existing.face == face) {
                return existing;
            }
        }

        TrueTypeFont trueType = face.font();
        OpenTypeLayout layout = OpenTypeLayout.tryCreate(trueType);
        int type0Object = update.reserve();
        int cidFontObject = update.reserve();
        int descriptorObject = update.reserve();
        int fontFileObject = update.reserve();
        int toUnicodeObject = update.reserve();
        PdfEmbeddedFont result = new PdfEmbeddedFont(face, trueType, layout, new TextShaper(trueType, layout, true, true), fontFileObject, descriptorObject,
                cidFontObject, type0Object, toUnicodeObject, "RgltF" + embedded.size());
        embedded.add(result);
        return result;
    }

    /** The glyphs of a line in an embedded font: shaped (ligatures, kerning, right-to-left order), else by the cmap. */
    private static List<ShapedGlyph> shape(PdfEmbeddedFont embedded, String line) {
        List<ShapedGlyph> shaped = embedded.shaper != null ? embedded.shaper.shape(line) : null;
        if (shaped != null) {
            return shaped;
        }

        double scale = 1000.0 / embedded.font.unitsPerEm();
        List<ShapedGlyph> glyphs = new ArrayList<>();
        int cluster = 0;
        for (int codePoint : TextShaper.codePoints(line)) {
            int glyph = embedded.font.glyphId(codePoint);
            glyphs.add(new ShapedGlyph(glyph, embedded.font.advanceWidth(glyph) * scale, 0, 0, 0, cluster++));
        }
        return glyphs;
    }

    /**
     * A normal appearance for a text or choice value: Helvetica or the embedded font in the size and colour of
     * {@code /DA} (a size of 0 fits the height), aligned by {@code /Q}, one line in the middle or several lines from the
     * top, clipped to the box.
     *
     * @param field the field
     * @param widget the widget whose rectangle and look the appearance takes
     * @param text the value as shown
     * @param face the embedded font that draws it; null for Helvetica
     * @param selected the chosen entries of a list box, which is drawn with all its entries; null for other fields
     */
    private int writeTextAppearance(PdfAcroFormTree.Field field, PdfAcroFormTree.Widget widget, String text, FontFace face, Set<String> selected) {
        double[] size2 = rectSize(widget.dictionary());
        double width = size2[0];
        double height = size2[1];
        PdfDictionary look = file.dictionary(widget.dictionary().get("MK"));
        Double rotation = look != null ? file.number(look.get("R")) : null;
        if (rotation != null && rotation % 360 != 0) {
            warnings.add("PDF: a widget of the field \"" + field.name + "\" is rotated; its value is drawn unrotated.");
        }

        Appearance parsed = parseAppearance(field.appearance);
        double size = parsed.size();
        String color = parsed.color();
        if (size <= 0) {
            size = field.multiline() ? 10 : Math.clamp((height - 4) / 1.15, 4, 12);
        }

        // Background and border as the widget asks for them (/MK BG and BC, /BS W), as a viewer draws a field.
        PdfValue borderColor = look != null ? look.get("BC") : null;
        PdfDictionary borderStyle = file.dictionary(widget.dictionary().get("BS"));
        Double borderWidth = borderStyle != null ? file.number(borderStyle.get("W")) : null;
        double border = color(borderColor, true) != null ? Math.max(0, borderWidth != null ? borderWidth : 1) : 0;
        StringBuilder content = new StringBuilder();
        String fill = color(look != null ? look.get("BG") : null, false);
        if (fill != null) {
            content.append("q ").append(fill).append(" 0 0 ").append(f3(width)).append(' ').append(f3(height)).append(" re f Q\n");
        }

        if (border > 0) {
            content.append("q ").append(color(borderColor, true)).append(' ').append(f3(border)).append(" w ").append(f3(border / 2)).append(' ')
                    .append(f3(border / 2)).append(' ').append(f3(Math.max(0, width - border))).append(' ').append(f3(Math.max(0, height - border)))
                    .append(" re S Q\n");
        }

        double inset = 1 + border;
        PdfEmbeddedFont font = face == null ? null : embedded(face);
        double line = size * 1.15;

        // A list box shows its entries from the top, the chosen ones on a highlight (as viewers draw it).
        List<String> entries = field.kind() == PdfFormFieldKind.LIST_BOX ? field.choiceOptions(file).stream().map(PdfFormOption::text).toList() : null;
        if (entries != null && selected != null) {
            for (int row = 0; row < entries.size(); row++) {
                if (selected.contains(entries.get(row))) {
                    double top = height - inset - row * line;
                    content.append("q 0.6 0.75 0.85 rg ").append(f3(inset)).append(' ').append(f3(top - line)).append(' ')
                            .append(f3(Math.max(0, width - 2 * inset))).append(' ').append(f3(line)).append(" re f Q\n");
                }
            }
        }

        content.append("/Tx BMC\nq\n");
        String resource = font != null ? font.resourceName : FONT_RESOURCE;
        double fontSize = size;
        ToDoubleFunction<String> measure = font == null ? piece -> textWidth(piece, fontSize) : piece -> {
            double sum = 0;
            for (ShapedGlyph glyph : shape(font, piece)) {
                sum += glyph.advance() + glyph.kern();
            }
            return sum * fontSize / 1000;
        };
        content.append(f3(inset)).append(' ').append(f3(inset)).append(' ').append(f3(Math.max(0, width - 2 * inset))).append(' ')
                .append(f3(Math.max(0, height - 2 * inset))).append(" re W n\nBT\n/").append(resource).append(' ').append(f3(size)).append(" Tf\n")
                .append(color).append('\n');

        // A password field shows a star for each character, never the value.
        String single = (field.flags & (1 << 13)) != 0 && "Tx".equals(field.type)
                ? "*".repeat(TextShaper.codePoints(text).length)
                : text.replace('\n', ' ').replace('\r', ' ');
        double middle = (height - size) / 2 + size * 0.22;
        if ((field.flags & (1 << 24)) != 0 && field.maxLength != null && field.maxLength > 0 && !field.multiline() && entries == null) {
            // A comb field: each character in the middle of its own cell of the width divided by the maximum length.
            double cell = Math.max(0, width - 2 * inset) / field.maxLength;
            int index = 0;
            for (int codePoint : TextShaper.codePoints(single)) {
                String piece = new String(Character.toChars(codePoint));
                show(content, font, piece, inset + index++ * cell + (cell - measure.applyAsDouble(piece)) / 2, middle);
            }
        } else {
            List<String> lines = entries != null ? entries : field.multiline() ? wrap(text, width - 2 * (inset + 1), measure) : List.of(single);
            double y = entries != null || field.multiline() ? height - inset - 1 - size * 0.905 : middle;
            for (String piece : lines) {
                double lineWidth = measure.applyAsDouble(piece);
                double x = switch (field.alignment) {
                    case 1 -> (width - lineWidth) / 2;
                    case 2 -> width - inset - 1 - lineWidth;
                    default -> inset + 1;
                };
                show(content, font, piece, x, y);
                y -= line;
            }
        }

        content.append("ET\nQ\nEMC\n");
        int form = update.reserve();
        ownForms.put(form, new double[] {0, 0, width, height});
        byte[] data = content.toString().getBytes(StandardCharsets.ISO_8859_1);
        String dictionary = "/Type /XObject /Subtype /Form /BBox [0 0 " + f3(width) + " " + f3(height) + "] /Resources << /Font << /" + resource + " "
                + (font == null ? font() : font.type0Object) + " 0 R >> >>";
        update.writeStreamObject(form, data, dictionary);
        return form;
    }

    private static void show(StringBuilder content, PdfEmbeddedFont font, String piece, double x, double y) {
        content.append("1 0 0 1 ").append(f3(x)).append(' ').append(f3(y)).append(" Tm\n");
        if (font == null) {
            content.append(literal(piece)).append(" Tj\n");
            return;
        }

        List<ShapedGlyph> glyphs = shape(font, piece);
        font.recordShaped(piece, glyphs);
        content.append(new String(new PdfContentWriter().showShapedGlyphs(glyphs).toArray(), StandardCharsets.US_ASCII));
    }

    /** A colour of /MK (1 gray, 3 RGB or 4 CMYK numbers) as a fill or stroke operator; null for none (an empty array). */
    private String color(PdfValue value, boolean stroke) {
        PdfArray array = file.array(value);
        List<String> numbers = new ArrayList<>();
        for (PdfValue item : array != null ? array.items() : List.<PdfValue>of()) {
            Double number = file.number(item);
            numbers.add(f3(Math.clamp(number != null ? number : 0, 0, 1)));
        }
        String text = String.join(" ", numbers);
        return switch (numbers.size()) {
            case 1 -> text + (stroke ? " G" : " g");
            case 3 -> text + (stroke ? " RG" : " rg");
            case 4 -> text + (stroke ? " K" : " k");
            default -> null;
        };
    }

    private int font() {
        if (font != null) {
            return font;
        }

        font = update.reserve();
        update.writeObject(font, tokens -> tokens.writeDictionary(dictionary -> {
            dictionary.writeName("Type");
            dictionary.writeName("Font");
            dictionary.writeName("Subtype");
            dictionary.writeName("Type1");
            dictionary.writeName("BaseFont");
            dictionary.writeName("Helvetica");
            dictionary.writeName("Encoding");
            dictionary.writeName("WinAnsiEncoding");
        }));
        return font;
    }

    /** The font size and the colour operator of a default appearance. */
    record Appearance(double size, String color) {}

    /** The font size and the colour operator of a default appearance such as {@code /Helv 0 Tf 0 g}. */
    static Appearance parseAppearance(String appearance) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (char c : (appearance != null ? appearance : "").toCharArray()) {
            if (NetChar.isWhiteSpace(c)) {
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            tokens.add(current.toString());
        }

        double size = 0;
        String color = "0 g";
        for (int index = 0; index < tokens.size(); index++) {
            switch (tokens.get(index)) {
                case "Tf" -> {
                    if (!Double.isNaN(number(tokens, index - 1))) {
                        size = Math.clamp(number(tokens, index - 1), 0, 300);
                    }
                }
                case "g" -> {
                    if (!Double.isNaN(number(tokens, index - 1))) {
                        color = f3(number(tokens, index - 1)) + " g";
                    }
                }
                case "rg" -> {
                    if (index >= 3 && numbers(tokens, index, 3)) {
                        color = f3(number(tokens, index - 3)) + " " + f3(number(tokens, index - 2)) + " " + f3(number(tokens, index - 1)) + " rg";
                    }
                }
                case "k" -> {
                    if (index >= 4 && numbers(tokens, index, 4)) {
                        color = f3(number(tokens, index - 4)) + " " + f3(number(tokens, index - 3)) + " " + f3(number(tokens, index - 2)) + " "
                                + f3(number(tokens, index - 1)) + " k";
                    }
                }
                default -> {
                }
            }
        }
        return new Appearance(size, color);
    }

    private static boolean numbers(List<String> tokens, int index, int count) {
        for (int back = 1; back <= count; back++) {
            if (Double.isNaN(number(tokens, index - back))) {
                return false;
            }
        }
        return true;
    }

    private static double number(List<String> tokens, int at) {
        Double number = at >= 0 ? NetFormat.tryParseDouble(tokens.get(at)) : null;
        return number != null && Double.isFinite(number) ? number : Double.NaN;
    }

    private static double textWidth(String text, double size) {
        double sum = 0;
        for (int index = 0; index < text.length(); index++) {
            sum += HELVETICA.width(text.charAt(index));
        }
        return sum * size / 1000;
    }

    /** Lines of at most {@code width}: the paragraphs of the text broken at spaces (a long word stays whole). */
    private static List<String> wrap(String text, double width, ToDoubleFunction<String> measure) {
        List<String> lines = new ArrayList<>();
        double space = measure.applyAsDouble(" ");
        for (String paragraph : text.replace("\r\n", "\n").split("\n", -1)) {
            // The width of the line is kept, not measured again for each word: a long line in a wide field stays linear.
            StringBuilder line = new StringBuilder();
            double lineWidth = 0;
            for (String word : paragraph.split(" ", -1)) {
                double wordWidth = measure.applyAsDouble(word);
                if (!line.isEmpty() && lineWidth + space + wordWidth > width) {
                    lines.add(line.toString());
                    line.setLength(0);
                    line.append(word);
                    lineWidth = wordWidth;
                } else {
                    if (!line.isEmpty()) {
                        line.append(' ');
                        lineWidth += space;
                    }
                    line.append(word);
                    lineWidth += wordWidth;
                }
            }
            lines.add(line.toString());
        }
        return lines;
    }

    private static String literal(String text) {
        StringBuilder builder = new StringBuilder("(");
        for (byte b : PdfWinAnsi.encode(text)) {
            int value = b & 0xFF;
            if (value == '(' || value == ')' || value == '\\') {
                builder.append('\\').append((char) value);
            } else if (value < 32 || value > 126) {
                String octal = Integer.toOctalString(value);
                builder.append('\\').append("0".repeat(3 - octal.length())).append(octal);
            } else {
                builder.append((char) value);
            }
        }
        return builder.append(')').toString();
    }

    private double[] rectSize(PdfDictionary widget) {
        double[] rect = rect(widget);
        return new double[] {Math.max(1, rect[2] - rect[0]), Math.max(1, rect[3] - rect[1])};
    }

    /** The widget's rectangle, normalised so the first corner is the lower left one. */
    private double[] rect(PdfDictionary widget) {
        double[] values = numbers(widget.get("Rect"));
        return values.length == 4
                ? new double[] {Math.min(values[0], values[2]), Math.min(values[1], values[3]), Math.max(values[0], values[2]), Math.max(values[1], values[3])}
                : new double[] {0, 0, 0, 0};
    }

    /** The numbers of an array (0 for an item that is none); empty for no array. */
    private double[] numbers(PdfValue value) {
        PdfArray array = file.array(value);
        if (array == null) {
            return new double[0];
        }
        double[] result = new double[array.items().size()];
        for (int index = 0; index < result.length; index++) {
            Double number = file.number(array.items().get(index));
            result[index] = number != null ? number : 0;
        }
        return result;
    }

    private static String f3(double value) {
        return NetFormat.fixed(value, 3);
    }

    // --- Flattening ------------------------------------------------------------------------------------------------

    private record Placed(PdfAcroFormTree.Field field, PdfAcroFormTree.Widget widget) {}

    private void flattenFields(List<PdfAcroFormTree.Field> fields) {
        Map<Integer, Placed> widgets = new HashMap<>();
        for (PdfAcroFormTree.Field field : fields) {
            for (PdfAcroFormTree.Widget widget : field.widgets) {
                if (widget.number() != null) {
                    widgets.put(widget.number(), new Placed(field, widget));
                } else {
                    warnings.add("PDF: a widget of the field \"" + field.name + "\" is not an object of its own; it stays a field.");
                }
            }
        }

        for (PdfPages.PageRef pageRef : tree.pages()) {
            int page = pageRef.page();
            PdfDictionary inherited = pageRef.inherited();
            List<PdfValue> annotations = tree.annotations(page);
            Set<Integer> ours = new HashSet<>();
            for (PdfValue annotation : annotations) {
                if (annotation instanceof PdfReference reference && widgets.containsKey(reference.objectNumber())) {
                    ours.add(reference.objectNumber());
                }
            }
            if (ours.isEmpty()) {
                continue;
            }

            // The names of the drawn forms are new on the page: a page flattened before already has some.
            PdfDictionary pageDictionary = file.dictionary(file.object(page));
            PdfValue ownResources = pageDictionary != null ? pageDictionary.get("Resources") : null;
            PdfDictionary resources = file.dictionary(ownResources != null ? ownResources : inherited.get("Resources"));
            PdfDictionary existing = resources != null ? file.dictionary(resources.get("XObject")) : null;
            Set<String> taken = existing != null ? existing.entries().keySet() : Set.of();
            int next = 0;
            StringBuilder drawing = new StringBuilder("Q\n");
            Map<String, PdfValue> forms = new LinkedHashMap<>();
            Set<Integer> drawn = new HashSet<>();
            for (PdfValue annotation : annotations) {
                if (!(annotation instanceof PdfReference reference) || !ours.contains(reference.objectNumber()) || !drawn.add(reference.objectNumber())) {
                    continue;
                }
                Placed placed = widgets.get(reference.objectNumber());
                PdfReference form = appearance(placed.field(), placed.widget());
                if (form != null) {
                    String name;
                    do {
                        name = "RgltFlat" + next++;
                    } while (taken.contains(name));

                    forms.put(name, form);
                    drawing.append("q\n").append(placement(form, placed.widget())).append(" cm\n/").append(name).append(" Do\nQ\n");
                }
            }

            List<PdfValue> left = new ArrayList<>();
            for (PdfValue annotation : annotations) {
                if (!(annotation instanceof PdfReference reference && ours.contains(reference.objectNumber()))) {
                    left.add(annotation);
                }
            }
            rewritePage(page, inherited, left, drawing.toString(), forms);
        }

        removeFromTree(fields);
    }

    /**
     * Removes the flattened fields from the field tree: from the kids of their parents, and a parent left without kids
     * from its own parent in turn, up to {@code /Fields}; the whole form goes when no field is left.
     */
    private void removeFromTree(List<PdfAcroFormTree.Field> fields) {
        Set<Integer> removed = new LinkedHashSet<>();
        for (PdfAcroFormTree.Field field : fields) {
            if (field.number != null) {
                removed.add(field.number);
            } else {
                warnings.add("PDF: the field \"" + field.name + "\" is not an object of its own; it stays in the form without its widgets.");
            }
        }

        NetDictionary<Integer, List<PdfValue>> kids = new NetDictionary<>();
        Deque<Integer> queue = new ArrayDeque<>(removed);
        while (!queue.isEmpty()) {
            int node = queue.poll();
            Integer parent = tree.parents().get(node);
            if (parent == null || removed.contains(parent)) {
                continue;
            }

            List<PdfValue> left = kids.get(parent);
            if (left == null) {
                PdfDictionary parentDictionary = file.dictionary(file.object(parent));
                PdfArray array = parentDictionary != null ? file.array(parentDictionary.get("Kids")) : null;
                left = new ArrayList<>(array != null ? array.items() : List.of());
                kids.put(parent, left);
            }

            left.removeIf(kid -> kid instanceof PdfReference reference && removed.contains(reference.objectNumber()));
            if (left.isEmpty()) {
                removed.add(parent);
                kids.remove(parent);
                queue.add(parent);
            }
        }

        kids.forEach((parent, left) -> {
            if (!removed.contains(parent)) {
                change(parent, "Kids", new PdfArray(left));
            }
        });

        PdfArray fieldArray = file.array(tree.acroForm().get("Fields"));
        List<PdfValue> tops = new ArrayList<>();
        for (PdfValue top : fieldArray != null ? fieldArray.items() : List.<PdfValue>of()) {
            if (!(top instanceof PdfReference reference && removed.contains(reference.objectNumber()))) {
                tops.add(top);
            }
        }
        if (tops.isEmpty()) {
            change(((PdfReference) file.trailer().get("Root")).objectNumber(), "AcroForm", null);
            if (tree.acroForm().get("XFA") != null) {
                warnings.add("PDF: the XFA form is removed with the AcroForm.");
            }
            return;
        }

        changeForm("Fields", new PdfArray(tops));
        dropXfa();
    }

    /**
     * The normal appearance to draw: the stream of the widget's state for a button, the stream for any other field; a
     * text or choice field without one (or in a form that asks viewers to make them) gets one from its value. Null for a
     * hidden widget or one without an appearance.
     */
    private PdfReference appearance(PdfAcroFormTree.Field field, PdfAcroFormTree.Widget widget) {
        Long flags = file.integer(widget.dictionary().get("F"));
        if (((flags != null ? flags : 0) & (2 | 32)) != 0) {
            return null; // hidden or not shown
        }

        PdfDictionary appearances = file.dictionary(widget.dictionary().get("AP"));
        PdfValue normal = appearances != null ? appearances.get("N") : null;
        boolean needAppearances = file.resolve(tree.acroForm().get("NeedAppearances")) instanceof PdfBoolean need && need.value();
        PdfFormFieldKind kind = field.kind();
        if (kind == PdfFormFieldKind.LIST_BOX && (normal == null || needAppearances)) {
            // A list box draws all its entries with the chosen ones (its value, one or an array) highlighted.
            List<String> values = new ArrayList<>();
            PdfValue resolved = file.resolve(field.value);
            if (resolved instanceof PdfString one) {
                values.add(PdfTextString.decode(one.bytes()));
            } else if (resolved instanceof PdfArray many) {
                for (PdfValue item : many.items()) {
                    if (file.resolve(item) instanceof PdfString text) {
                        values.add(PdfTextString.decode(text.bytes()));
                    }
                }
            }
            List<PdfFormOption> choices = field.choiceOptions(file);
            Set<String> selected = new HashSet<>();
            for (PdfFormOption option : choices) {
                if (values.contains(option.exportValue())) {
                    selected.add(option.text());
                }
            }
            String texts = String.join("\n", choices.stream().map(PdfFormOption::text).toList());
            FontFace listFace = faceFor(texts, field.name);
            if (listFace != null || PdfWinAnsi.canEncode(texts)) {
                return new PdfReference(writeTextAppearance(field, widget, "", listFace, selected));
            }
        }

        if ((kind == PdfFormFieldKind.TEXT || kind == PdfFormFieldKind.COMBO_BOX || kind == PdfFormFieldKind.LIST_BOX)
                && (normal == null || needAppearances) && file.resolve(field.value) instanceof PdfString value) {
            String text = PdfTextString.decode(value.bytes());
            for (PdfFormOption option : field.choiceOptions(file)) {
                if (option.exportValue().equals(text)) {
                    text = option.text();
                    break;
                }
            }

            FontFace face = faceFor(text, field.name);
            if (face != null || PdfWinAnsi.canEncode(text)) {
                return new PdfReference(writeTextAppearance(field, widget, text, face, null));
            }
            warnings.add("PDF: the value of the field \"" + field.name
                    + "\" has characters Helvetica cannot show and no font of the options has them all; its own appearance is drawn.");
        }

        if (normal instanceof PdfReference stream && file.stream(stream) != null) {
            return stream;
        }

        if (file.dictionary(normal) instanceof PdfDictionary states) {
            String state = file.name(widget.dictionary().get("AS"));
            return states.get(state != null ? state : "Off") instanceof PdfReference chosen && file.stream(chosen) != null ? chosen : null;
        }
        return null;
    }

    /**
     * The matrix that places a form XObject in the widget's rectangle (ISO 32000-1, 12.5.5): its bounding box,
     * transformed by its own matrix, is scaled and moved onto the rectangle.
     */
    private String placement(PdfReference form, PdfAcroFormTree.Widget widget) {
        double[] own = ownForms.get(form.objectNumber());
        PdfDictionary dictionary = own != null ? null : file.stream(form).dictionary();
        double[] bbox = dictionary != null ? numbers(dictionary.get("BBox")) : new double[0];
        double[] box = own != null ? own : bbox.length == 4 ? bbox : new double[] {0, 0, 1, 1};
        double[] m = dictionary != null ? numbers(dictionary.get("Matrix")) : new double[0];
        double[] matrix = m.length == 6 ? m : new double[] {1, 0, 0, 1, 0, 0};
        double[][] points = {{box[0], box[1]}, {box[2], box[1]}, {box[0], box[3]}, {box[2], box[3]}};
        double left = Double.POSITIVE_INFINITY;
        double bottom = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY;
        double top = Double.NEGATIVE_INFINITY;
        for (double[] point : points) {
            double x = matrix[0] * point[0] + matrix[2] * point[1] + matrix[4];
            double y = matrix[1] * point[0] + matrix[3] * point[1] + matrix[5];
            left = Math.min(left, x);
            bottom = Math.min(bottom, y);
            right = Math.max(right, x);
            top = Math.max(top, y);
        }
        double[] rect = rect(widget.dictionary());
        double scaleX = right - left > 1e-9 ? (rect[2] - rect[0]) / (right - left) : 1;
        double scaleY = top - bottom > 1e-9 ? (rect[3] - rect[1]) / (top - bottom) : 1;
        return NetFormat.fixed(scaleX, 6) + " 0 0 " + NetFormat.fixed(scaleY, 6) + " " + f3(rect[0] - left * scaleX) + " " + f3(rect[1] - bottom * scaleY);
    }

    /**
     * A new revision of a page: its content wrapped in q…Q with the drawing after it, the forms among its XObjects (its
     * resources written into the page, also when inherited), the widgets left out of its annotations.
     */
    private void rewritePage(int page, PdfDictionary inherited, List<PdfValue> annotations, String drawing, Map<String, PdfValue> forms) {
        PdfDictionary dictionary = file.dictionary(file.object(page));
        int open = update.reserve();
        update.writeStreamObject(open, "q\n".getBytes(StandardCharsets.US_ASCII));
        int close = update.reserve();
        update.writeStreamObject(close, drawing.getBytes(StandardCharsets.US_ASCII));
        List<PdfValue> contents = new ArrayList<>();
        contents.add(new PdfReference(open));
        PdfValue existing = dictionary.get("Contents");
        if (existing instanceof PdfReference single && file.stream(single) != null) {
            contents.add(single);
        } else if (file.array(existing) instanceof PdfArray array) {
            contents.addAll(array.items());
        }

        contents.add(new PdfReference(close));
        PdfValue ownResources = dictionary.get("Resources");
        PdfDictionary resources = file.dictionary(ownResources != null ? ownResources : inherited.get("Resources"));
        Map<String, PdfValue> entries = new LinkedHashMap<>(resources != null ? resources.entries() : Map.of());
        PdfDictionary existingForms = file.dictionary(entries.get("XObject"));
        Map<String, PdfValue> xobjects = new LinkedHashMap<>(existingForms != null ? existingForms.entries() : Map.of());
        xobjects.putAll(forms);
        entries.put("XObject", new PdfDictionary(xobjects));
        change(page, "Contents", new PdfArray(contents));
        change(page, "Resources", new PdfDictionary(entries));
        change(page, "Annots", annotations.isEmpty() ? null : new PdfArray(annotations));
    }

    // --- The update ------------------------------------------------------------------------------------------------

    /** The XFA form would win over the filled fields in viewers that know it: it is removed and reported. */
    private void dropXfa() {
        if (tree.acroForm().get("XFA") != null) {
            changeForm("XFA", null);
            warnings.add("PDF: the XFA form is removed, so viewers show the AcroForm fields.");
        }
    }

    /** A change of the AcroForm: in its own object, or in the catalog when it stands there directly. */
    private void changeForm(String key, PdfValue value) {
        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        if (catalog.get("AcroForm") instanceof PdfReference form) {
            change(form.objectNumber(), key, value);
            return;
        }

        // A form in the catalog itself: its entries collect the changes and the catalog gets the whole form anew.
        if (inlineForm == null) {
            inlineForm = new NetDictionary<>(tree.acroForm().entries());
        }
        inlineForm.apply(key, value);
        change(((PdfReference) file.trailer().get("Root")).objectNumber(), "AcroForm", new PdfDictionary(inlineForm.toMap()));
    }

    private void change(int number, String key, PdfValue value) {
        changes.computeIfAbsent(number, ignored -> new LinkedHashMap<>()).put(key, value);
    }

    private byte[] complete() {
        // Nothing to change (no value filled, nothing flattened): the file as it is, without an empty revision.
        if (changes.isEmpty() && embedded.isEmpty()) {
            return original;
        }

        // The signed bytes stay, but the update changes what the signature covered: said here, not found in a viewer.
        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        PdfDictionary permissions = catalog != null ? file.dictionary(catalog.get("Perms")) : null;
        if (permissions != null && permissions.get("DocMDP") != null
                || tree.fields().stream().anyMatch(field -> field.kind() == PdfFormFieldKind.SIGNATURE && field.value != null)) {
            warnings.add(flatten
                    ? "PDF: the file is signed or certified; flattening changes its pages, so viewers will report the signature as broken."
                    : "PDF: the file is signed or certified; the filled values are changes after the signature, which viewers report and a certification or a field lock may forbid.");
        }

        for (PdfEmbeddedFont font : embedded) {
            PdfTrueTypeFontManager.write(update, font);
        }

        // The update writes revisions with generation 0 and refers to objects as generation 0, as Reglet parses them; a
        // form whose objects have another generation may then be read differently by strict readers.
        for (int number : changes.keySet()) {
            if (file.generationOf(number) != 0) {
                warnings.add("PDF: object " + number + " of the form has generation " + file.generationOf(number)
                        + "; the update writes generation 0, which strict readers may not match.");
                break;
            }
        }

        for (Map.Entry<Integer, Map<String, PdfValue>> change : changes.entrySet()) {
            int number = change.getKey();
            PdfDictionary dictionary = file.dictionary(file.object(number));
            if (dictionary == null) {
                throw new DocumentValidationException("PDF: object " + number + " is not a dictionary.");
            }
            NetDictionary<String, PdfValue> entries = new NetDictionary<>(dictionary.entries());
            change.getValue().forEach(entries::apply);
            PdfDictionary revised = new PdfDictionary(entries.toMap());
            update.writeObject(number, tokens -> PdfPageOperations.writeValue(tokens, revised));
        }

        return update.complete();
    }

    /**
     * A map that enumerates like .NET's {@code Dictionary}: in insertion order, except that a new key takes the slot of the
     * most recently removed one (C# writes the entries of a revised object in that order).
     */
    private static final class NetDictionary<K, V> {
        private final List<K> slots = new ArrayList<>();
        private final Deque<Integer> free = new ArrayDeque<>();
        private final Map<K, V> values = new HashMap<>();

        NetDictionary() {}

        NetDictionary(Map<K, V> source) {
            source.forEach(this::put);
        }

        V get(K key) {
            return values.get(key);
        }

        void put(K key, V value) {
            if (values.put(key, value) == null) {
                if (free.isEmpty()) {
                    slots.add(key);
                } else {
                    slots.set(free.pop(), key);
                }
            }
        }

        void remove(K key) {
            if (values.remove(key) != null) {
                int slot = slots.indexOf(key);
                slots.set(slot, null);
                free.push(slot);
            }
        }

        /** Sets the key, or removes it for a null value. */
        void apply(K key, V value) {
            if (value == null) {
                remove(key);
            } else {
                put(key, value);
            }
        }

        void forEach(java.util.function.BiConsumer<K, V> action) {
            for (K key : slots) {
                if (key != null) {
                    action.accept(key, values.get(key));
                }
            }
        }

        Map<K, V> toMap() {
            Map<K, V> result = new LinkedHashMap<>();
            forEach(result::put);
            return result;
        }
    }
}
