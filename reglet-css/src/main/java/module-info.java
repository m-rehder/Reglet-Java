/** Lays HTML out with CSS and writes it as PDF for Reglet. */
module com.maganati.reglet.css {
    requires transitive com.maganati.reglet.core;
    requires transitive com.maganati.reglet.fonts;
    requires transitive com.maganati.reglet.html;
    requires transitive com.maganati.reglet.pdf;

    exports com.maganati.reglet.css;
}
