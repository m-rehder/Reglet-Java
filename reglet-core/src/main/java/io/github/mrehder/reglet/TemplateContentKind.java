package io.github.mrehder.reglet;

/** Kind of content that is bound to a template placeholder. The kind decides whether the placeholder is replaced within the surrounding paragraph (inline) or receives its own area (block). */
public enum TemplateContentKind {
    /** Inline content such as text or a page number field; the surrounding paragraph remains. */
    INLINE,
    /** Block content such as paragraphs, headings, lists, tables, images or page breaks. */
    BLOCK,
}
