/** HTML reader and writer for Reglet (a documented subset of HTML and CSS). */
module com.maganati.reglet.html {
    requires transitive com.maganati.reglet.core;

    exports com.maganati.reglet.html;
    exports com.maganati.reglet.html.internal to com.maganati.reglet.css;
}
