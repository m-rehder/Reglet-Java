package io.github.mrehder.reglet;

/** What the bytes of an {@link EmbeddedObject} are. */
public enum EmbeddedObjectKind {
    /** An OLE compound file (DOCX {@code oleObjectN.bin}, ODT {@code draw:object-ole}). */
    OLE_STORAGE,
    /** An Open XML package such as an embedded workbook (DOCX {@code PackageN.xlsx}); DOCX only. */
    PACKAGE,
}
