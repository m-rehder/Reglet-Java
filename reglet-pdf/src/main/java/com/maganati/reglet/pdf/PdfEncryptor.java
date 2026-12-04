package com.maganati.reglet.pdf;

/**
 * Encrypts the strings and streams of objects as they are written: of a new file ({@link PdfStandardSecurity}) or of an
 * incremental update of an encrypted file with its own key and method ({@link PdfDecryptor}).
 */
interface PdfEncryptor {
    /** Encrypts a string of the object. */
    byte[] encrypt(byte[] data, int objectNumber);

    /** Encrypts the data of a stream object. */
    byte[] encryptStream(byte[] data, int objectNumber);
}
