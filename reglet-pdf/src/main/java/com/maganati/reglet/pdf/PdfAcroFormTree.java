package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfName;
import com.maganati.reglet.pdf.internal.PdfPages;
import com.maganati.reglet.pdf.internal.PdfReference;
import com.maganati.reglet.pdf.internal.PdfString;
import com.maganati.reglet.pdf.internal.PdfTextString;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The terminal fields of {@code /AcroForm /Fields} with their inherited entries and widgets (ADR-0052). */
final class PdfAcroFormTree {
    private static final int MAX_DEPTH = 32;

    /** A widget annotation of a field: its object number (null when it stands directly in its parent) and dictionary. */
    record Widget(Integer number, PdfDictionary dictionary) {}

    /** A terminal field with the entries it inherits. */
    static final class Field {
        final String name;
        final Integer number;
        final PdfDictionary dictionary;
        final int top;
        final String type;
        final long flags;
        final PdfValue value;
        final PdfArray options;
        final String appearance;
        final int alignment;
        final Long maxLength;
        final List<Widget> widgets = new ArrayList<>();

        Field(String name, Integer number, PdfDictionary dictionary, int top, Inherited inherited) {
            this.name = name;
            this.number = number;
            this.dictionary = dictionary;
            this.top = top;
            type = inherited.type();
            flags = inherited.flags();
            value = inherited.value();
            options = inherited.options();
            appearance = inherited.appearance();
            alignment = inherited.alignment();
            maxLength = inherited.maxLength();
        }

        PdfFormFieldKind kind() {
            if ("Btn".equals(type)) {
                return (flags & (1 << 16)) != 0 ? PdfFormFieldKind.PUSH_BUTTON
                        : (flags & (1 << 15)) != 0 ? PdfFormFieldKind.RADIO_BUTTON : PdfFormFieldKind.CHECK_BOX;
            }
            if ("Ch".equals(type)) {
                return (flags & (1 << 17)) != 0 ? PdfFormFieldKind.COMBO_BOX : PdfFormFieldKind.LIST_BOX;
            }
            return "Sig".equals(type) ? PdfFormFieldKind.SIGNATURE : PdfFormFieldKind.TEXT;
        }

        boolean multiline() {
            return "Tx".equals(type) && (flags & (1 << 12)) != 0;
        }

        boolean editable() {
            return "Ch".equals(type) && (flags & (1 << 18)) != 0;
        }

        /** The entries of a choice field: a string, or an array of export value and text. */
        List<PdfFormOption> choiceOptions(PdfFile file) {
            List<PdfFormOption> result = new ArrayList<>();
            PdfArray array = file.array(options);
            for (PdfValue item : array != null ? array.items() : List.<PdfValue>of()) {
                if (file.resolve(item) instanceof PdfString text) {
                    String decoded = PdfTextString.decode(text.bytes());
                    result.add(new PdfFormOption(decoded, decoded));
                } else if (file.array(item) instanceof PdfArray pair && pair.items().size() >= 2 && file.resolve(pair.items().get(0)) instanceof PdfString export
                        && file.resolve(pair.items().get(1)) instanceof PdfString shown) {
                    result.add(new PdfFormOption(PdfTextString.decode(shown.bytes()), PdfTextString.decode(export.bytes())));
                }
            }
            return result;
        }

        /** The on state of a widget: the name of its normal appearance other than {@code Off}. */
        static String onState(PdfFile file, Widget widget) {
            PdfDictionary appearances = file.dictionary(widget.dictionary().get("AP"));
            PdfDictionary normal = appearances != null ? file.dictionary(appearances.get("N")) : null;
            if (normal == null) {
                return null;
            }
            for (String key : normal.entries().keySet()) {
                if (!key.equals("Off")) {
                    return key;
                }
            }
            return null;
        }

        PdfFormField describe(PdfFile file, PdfAcroFormTree tree) {
            PdfFormFieldKind kind = kind();
            PdfValue resolved = file.resolve(value);
            String text = null;
            if (resolved instanceof PdfString string) {
                text = PdfTextString.decode(string.bytes());
            } else if (resolved instanceof PdfName name) {
                text = name.name();
            } else if (resolved instanceof PdfArray array) {
                List<String> parts = new ArrayList<>();
                for (PdfValue item : array.items()) {
                    if (file.resolve(item) instanceof PdfString string) {
                        parts.add(PdfTextString.decode(string.bytes()));
                    }
                }
                text = String.join(", ", parts);
            }
            List<PdfFormOption> choices = switch (kind) {
                case COMBO_BOX, LIST_BOX -> choiceOptions(file);
                case CHECK_BOX, RADIO_BUTTON -> {
                    Set<String> states = new LinkedHashSet<>();
                    for (Widget widget : widgets) {
                        String state = onState(file, widget);
                        if (state != null) {
                            states.add(state);
                        }
                    }
                    yield states.stream().map(state -> new PdfFormOption(state, state)).toList();
                }
                default -> List.of();
            };
            Integer page = null;
            for (Widget widget : widgets) {
                if (widget.number() != null && tree.pageIndexes.get(widget.number()) instanceof Integer index) {
                    page = index;
                    break;
                }
            }
            return new PdfFormField(name, kind, text, choices, (flags & 1) != 0, (flags & 2) != 0, multiline(),
                    "Tx".equals(type) && maxLength != null ? (int) Math.min(maxLength, Integer.MAX_VALUE) : null, page);
        }
    }

    private record Inherited(String type, long flags, PdfValue value, PdfArray options, String appearance, int alignment, Long maxLength) {}

    private final PdfFile file;
    private final Set<Integer> visited = new HashSet<>();
    private final Map<Integer, Integer> pageIndexes = new HashMap<>();

    /** The parent object of each node of the field tree that is an object of its own (null at the top). */
    private final Map<Integer, Integer> parents = new HashMap<>();
    private final List<Field> fields = new ArrayList<>();
    private PdfDictionary acroForm;
    private List<PdfPages.PageRef> pages = List.of();

    private PdfAcroFormTree(PdfFile file) {
        this.file = file;
    }

    List<Field> fields() {
        return fields;
    }

    /** The parent object of each node of the field tree that is an object of its own (null at the top). */
    Map<Integer, Integer> parents() {
        return parents;
    }

    /** The catalog's AcroForm dictionary, null without a form. */
    PdfDictionary acroForm() {
        return acroForm;
    }

    /** The page objects in order with their inherited entries. */
    List<PdfPages.PageRef> pages() {
        return pages;
    }

    static PdfAcroFormTree load(PdfFile file, List<String> warnings) {
        PdfAcroFormTree tree = new PdfAcroFormTree(file);
        tree.pages = PdfPages.collectPages(file);
        for (int index = 0; index < tree.pages.size(); index++) {
            for (PdfValue annotation : tree.annotations(tree.pages.get(index).page())) {
                if (annotation instanceof PdfReference reference) {
                    tree.pageIndexes.putIfAbsent(reference.objectNumber(), index + 1);
                }
            }
        }

        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        tree.acroForm = catalog != null ? file.dictionary(catalog.get("AcroForm")) : null;
        if (tree.acroForm == null) {
            return tree;
        }

        PdfArray fields = file.array(tree.acroForm.get("Fields"));
        List<PdfValue> tops = fields != null ? fields.items() : List.of();
        for (int top = 0; top < tops.size(); top++) {
            // The form's own /DA and /Q are the defaults of every field (ISO 32000-1, 12.7.3.3).
            String formAppearance = file.resolve(tree.acroForm.get("DA")) instanceof PdfString da ? new String(da.bytes(), StandardCharsets.ISO_8859_1) : null;
            Long formAlignment = file.integer(tree.acroForm.get("Q"));
            tree.visit(tops.get(top), null, null, new Inherited(null, 0, null, null, formAppearance, (int) (formAlignment != null ? formAlignment : 0), null),
                    0, top);
        }

        if (tree.acroForm.get("XFA") != null) {
            warnings.add("PDF: the form also has an XFA form; viewers that know XFA show its data, not the AcroForm fields.");
        }
        if (tree.acroForm.get("CO") != null || tree.fields.stream().anyMatch(field -> file.dictionary(field.dictionary.get("AA")) instanceof PdfDictionary actions
                && actions.get("C") != null)) {
            warnings.add("PDF: the form calculates fields with JavaScript; Reglet does not run it, so computed fields keep their value.");
        }
        return tree;
    }

    /** The annotations of a page object. */
    List<PdfValue> annotations(int page) {
        PdfDictionary dictionary = file.dictionary(file.object(page));
        PdfArray annotations = dictionary != null ? file.array(dictionary.get("Annots")) : null;
        return annotations != null ? annotations.items() : List.of();
    }

    private void visit(PdfValue value, String parent, Integer parentNumber, Inherited inherited, int depth, int top) {
        Integer number = value instanceof PdfReference reference ? reference.objectNumber() : null;
        if (depth > MAX_DEPTH || number != null && !visited.add(number) || !(file.dictionary(value) instanceof PdfDictionary dictionary)) {
            return;
        }
        if (number != null) {
            parents.put(number, parentNumber);
        }

        String type = file.name(dictionary.get("FT"));
        Long flags = file.integer(dictionary.get("Ff"));
        PdfValue own = dictionary.get("V");
        PdfArray options = file.array(dictionary.get("Opt"));
        Long alignment = file.integer(dictionary.get("Q"));
        Long maxLength = file.integer(dictionary.get("MaxLen"));
        inherited = new Inherited(
                type != null ? type : inherited.type(),
                flags != null ? flags : inherited.flags(),
                own != null ? own : inherited.value(),
                options != null ? options : inherited.options(),
                file.resolve(dictionary.get("DA")) instanceof PdfString appearance ? new String(appearance.bytes(), StandardCharsets.ISO_8859_1) : inherited.appearance(),
                (int) (alignment != null ? (long) alignment : inherited.alignment()),
                maxLength != null ? maxLength : inherited.maxLength());
        String partial = file.resolve(dictionary.get("T")) instanceof PdfString title ? PdfTextString.decode(title.bytes()) : null;
        String name = partial == null ? (parent != null ? parent : "") : parent == null ? partial : parent + "." + partial;
        PdfArray kidArray = file.array(dictionary.get("Kids"));
        List<PdfValue> kids = kidArray != null ? kidArray.items() : List.of();
        if (kids.stream().anyMatch(kid -> file.dictionary(kid) instanceof PdfDictionary child && child.get("T") != null)) {
            for (PdfValue kid : kids) {
                visit(kid, name, number, inherited, depth + 1, top);
            }
            return;
        }

        Field field = new Field(name, number, dictionary, top, inherited);
        if (kids.isEmpty()) {
            field.widgets.add(new Widget(number, dictionary));
        } else {
            // A widget listed twice is one widget: each gets an appearance of its own when the field is filled.
            Set<Integer> listed = new HashSet<>();
            for (PdfValue kid : kids) {
                Integer kidNumber = kid instanceof PdfReference widgetReference ? widgetReference.objectNumber() : null;
                if ((kidNumber == null || listed.add(kidNumber)) && file.dictionary(kid) instanceof PdfDictionary widget) {
                    field.widgets.add(new Widget(kidNumber, widget));
                }
            }
        }
        fields.add(field);
    }
}
