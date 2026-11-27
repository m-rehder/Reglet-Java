/** Format-neutral document model of Reglet. */
module io.github.mrehder.reglet.core {
    exports io.github.mrehder.reglet;
    // Internal API for the format modules (C# InternalsVisibleTo).
    exports io.github.mrehder.reglet.internal to io.github.mrehder.reglet.xlsx;
    exports io.github.mrehder.reglet.internal.xml to io.github.mrehder.reglet.xlsx;
}
