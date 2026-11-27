package io.github.mrehder.reglet;

/** The error correction level of a QR code: the share of damaged codewords it survives. */
public enum QrErrorCorrection {
    /** About 7 percent. */
    LOW,
    /** About 15 percent (the default). */
    MEDIUM,
    /** About 25 percent. */
    QUARTILE,
    /** About 30 percent. */
    HIGH,
}
