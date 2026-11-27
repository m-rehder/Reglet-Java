/** Format-neutral document model of Reglet. */
module reglet.core {
    exports reglet;
    // Internal API for the format modules (C# InternalsVisibleTo).
    exports reglet.internal to reglet.xlsx;
    exports reglet.internal.xml to reglet.xlsx;
}
