package com.maganati.reglet;

import com.maganati.reglet.internal.Guard;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** A fillable form field (ADR-0024), placed in the text flow like a shape and also allowed in table cells and text boxes (ADR-0051). PDF writes an AcroForm widget, DOCX a content control, ODT a form control and HTML the matching {@code input}, {@code select} or {@code textarea}. */
public final class FormField extends Block implements Cloneable {
    private String value;
    private boolean checked;
    private String exportValue;
    private boolean multiline;
    private Integer maxLength;
    private boolean readOnly;
    private boolean required;
    private Length fontSize;
    private String toolTip;
    private String placeholder;

    private final FormFieldKind kind;
    private final String name;
    private final Length width;
    private final Length height;
    private final List<String> options;

    /** Creates a form field in the default size without options (not a drop-down). */
    public FormField(FormFieldKind kind, String name) {
        this(kind, name, null, null, null);
    }

    /**
     * Creates a form field.
     *
     * @param name the field name; unique in the document (radio buttons of one group share it), not empty, no period
     * @param width the width, null for the default (12 pt for boxes and buttons, else 150 pt)
     * @param height the height, null for the default (12 pt for boxes and buttons, else 20 pt)
     * @param options the entries of a drop-down; null for another kind
     * @throws IllegalArgumentException the name is empty or has a period, options are missing for a drop-down or given
     *     for another kind, or an entry is empty
     */
    public FormField(FormFieldKind kind, String name, Length width, Length height, Collection<String> options) {
        Objects.requireNonNull(kind, "kind");
        Guard.notBlank(name, "name");
        if (name.contains(".")) {
            throw new IllegalArgumentException("A field name must not contain a period.");
        }
        boolean small = kind == FormFieldKind.CHECK_BOX || kind == FormFieldKind.RADIO_BUTTON;
        this.width = width != null ? width : Length.fromPoints(small ? 12 : 150);
        this.height = height != null ? height : Length.fromPoints(small ? 12 : 20);
        if (this.width.points() <= 0 || this.height.points() <= 0) {
            throw new IllegalArgumentException("A form field needs a positive size.");
        }
        if ((options != null) != (kind == FormFieldKind.DROP_DOWN)) {
            throw new IllegalArgumentException("Only a drop-down has options, and a drop-down needs them.");
        }
        this.kind = kind;
        this.name = name;
        this.options = options == null ? null : List.copyOf(options);
        if (this.options != null && (this.options.isEmpty() || this.options.stream().anyMatch(String::isEmpty))) {
            throw new IllegalArgumentException("A drop-down needs at least one entry and no entry may be empty.");
        }
    }

    /** The kind. */
    public FormFieldKind kind() {
        return kind;
    }

    /** The field name. */
    public String name() {
        return name;
    }

    /** The width. */
    public Length width() {
        return width;
    }

    /** The height. */
    public Length height() {
        return height;
    }

    /** The entries of a drop-down; null for another kind. */
    public List<String> options() {
        return options;
    }

    /** The text of a text field or the selected entry of a drop-down (one of {@link #options()}). */
    public String value() {
        return value;
    }

    /** Returns a copy with {@link #value()} set. */
    public FormField withValue(String value) {
        if (value != null && options != null && !options.contains(value)) {
            throw new IllegalArgumentException("The value must be one of the options.");
        }
        FormField copy = copy();
        copy.value = value;
        return copy;
    }

    /** Whether a check box or radio button is checked. */
    public boolean checked() {
        return checked;
    }

    /** Returns a copy with {@link #checked()} set. */
    public FormField withChecked(boolean value) {
        FormField copy = copy();
        copy.checked = value;
        return copy;
    }

    /** The value the group takes when this radio button is chosen (required for a radio button; the values of one group differ). Ignored by the other kinds. */
    public String exportValue() {
        return exportValue;
    }

    /** Returns a copy with {@link #exportValue()} set. */
    public FormField withExportValue(String value) {
        FormField copy = copy();
        copy.exportValue = value;
        return copy;
    }

    /** Whether a text field takes several lines. */
    public boolean multiline() {
        return multiline;
    }

    /** Returns a copy with {@link #multiline()} set. */
    public FormField withMultiline(boolean value) {
        FormField copy = copy();
        copy.multiline = value;
        return copy;
    }

    /** The most characters a text field takes; null for no limit. */
    public Integer maxLength() {
        return maxLength;
    }

    /** Returns a copy with {@link #maxLength()} set. */
    public FormField withMaxLength(Integer value) {
        if (value != null && value < 1) {
            throw new IllegalArgumentException("maxLength must be at least 1.");
        }
        FormField copy = copy();
        copy.maxLength = value;
        return copy;
    }

    /** Whether the user may change the field. */
    public boolean readOnly() {
        return readOnly;
    }

    /** Returns a copy with {@link #readOnly()} set. */
    public FormField withReadOnly(boolean value) {
        FormField copy = copy();
        copy.readOnly = value;
        return copy;
    }

    /** Whether the field must be filled in before the form is submitted. */
    public boolean required() {
        return required;
    }

    /** Returns a copy with {@link #required()} set. */
    public FormField withRequired(boolean value) {
        FormField copy = copy();
        copy.required = value;
        return copy;
    }

    /** The font size of the text; 10 pt when null. */
    public Length fontSize() {
        return fontSize;
    }

    /** Returns a copy with {@link #fontSize()} set. */
    public FormField withFontSize(Length value) {
        FormField copy = copy();
        copy.fontSize = value;
        return copy;
    }

    /** The name a screen reader or tooltip shows (the PDF entry {@code TU}). */
    public String toolTip() {
        return toolTip;
    }

    /** Returns a copy with {@link #toolTip()} set. */
    public FormField withToolTip(String value) {
        FormField copy = copy();
        copy.toolTip = value;
        return copy;
    }

    /**
     * The text a text or choice field shows while it is empty, such as Word's "[Phone]" or "Click here to enter text."
     * (DOCX {@code w:showingPlcHdr}, the HTML {@code placeholder}, drawn grey in the PDF). It is not a value. ODT and RTF
     * form fields have none. Null for none.
     */
    public String placeholder() {
        return placeholder;
    }

    /** Returns a copy with {@link #placeholder()} set. */
    public FormField withPlaceholder(String value) {
        FormField copy = copy();
        copy.placeholder = value;
        return copy;
    }

    private FormField copy() {
        try {
            return (FormField) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
