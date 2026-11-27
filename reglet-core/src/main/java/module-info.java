/** Format-neutral document model of Reglet. */
module reglet.core {
    exports reglet;
    // Internal API for the format modules (C# InternalsVisibleTo).
    exports reglet.internal to reglet.xlsx, reglet.html;
    exports reglet.internal.xml to reglet.xlsx;
}
