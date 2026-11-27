/** Caller-provided TrueType fonts for Reglet. The internal package is exported to the writers once they are ported. */
module reglet.fonts {
    requires transitive reglet.core;

    exports reglet.fonts;
}
