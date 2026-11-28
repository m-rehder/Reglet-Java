package com.maganati.reglet.pdf;

/** Whether the paged HTML is a whole document or an element to embed in a host page. */
public enum HtmlOutput {
    /** A complete HTML document. */
    DOCUMENT,
    /** Only the root element and its scoped styles, without html, head and body. */
    FRAGMENT
}
