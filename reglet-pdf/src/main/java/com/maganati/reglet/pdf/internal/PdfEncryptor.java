package com.maganati.reglet.pdf.internal;

/**
 * Encrypts the strings and streams of objects as they are written: of a new file ({@link PdfStandardSecurity}) or of an
 * incremental update of an encrypted file with its own key and method ({@link PdfDecryptor}).
 */
public interface PdfEncryptor {
    /** Encrypts a string of the object. */
    public byte[] encrypt(byte[] data, int objectNumber);

    /** Encrypts the data of a stream object. */
    public byte[] encryptStream(byte[] data, int objectNumber);
}
