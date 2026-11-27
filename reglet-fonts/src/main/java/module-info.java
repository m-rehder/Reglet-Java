/** Caller-provided TrueType fonts for Reglet. The internal package is exported to the writers once they are ported. */
module io.github.mrehder.reglet.fonts {
    requires transitive io.github.mrehder.reglet.core;

    exports io.github.mrehder.reglet.fonts;
}
