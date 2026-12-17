/** Markdown (CommonMark with GitHub tables, strikethrough, task lists and autolinks) and plain text for Reglet (ADR-0053). */
module com.maganati.reglet.markdown {
    requires transitive com.maganati.reglet.core;
    requires com.maganati.reglet.html;

    exports com.maganati.reglet.markdown;
}
