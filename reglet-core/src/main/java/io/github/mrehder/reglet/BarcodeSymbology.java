package io.github.mrehder.reglet;

/** The symbology of a barcode created with {@link Barcode} (ADR-0023). */
public enum BarcodeSymbology {
    /** Code 128 (ISO/IEC 15417), character codes 0–127. */
    CODE128,
    /** EAN-13: 12 digits plus check digit (the check digit may be omitted). */
    EAN13,
    /** EAN-8: 7 digits plus check digit (the check digit may be omitted). */
    EAN8,
    /** QR code (ISO/IEC 18004): any text, versions 1-40, square. */
    QR_CODE,
}
