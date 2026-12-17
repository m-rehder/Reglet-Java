package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.UnsupportedFeatureException;
import java.util.Arrays;
import java.util.Objects;
import javax.crypto.Cipher;

/**
 * Decrypts strings and streams of an encrypted PDF. Supports the standard security handler with RC4 (R2/R3),
 * AES-128-CBC (R4/{@code AESV2}) and AES-256-CBC (V5/R5/R6/{@code AESV3}).
 */
public final class PdfDecryptor implements PdfEncryptor {
    public static final String WRONG_PASSWORD = "The PDF is encrypted and the password is wrong or missing.";

    private enum Method { NONE, RC4, AES128, AES256 }

    private final byte[] key;
    private final Method streams;
    private final Method strings;
    private final Method embeddedFiles;
    private final boolean encryptMetadata;

    /** Whether the file was opened with the owner password, which grants every right. */
    private final boolean owner;

    /** The permission bits of {@code /P} (ISO 32000-1, table 22); all set when the file names none. */
    private final int permissions;

    private PdfDecryptor(byte[] key, PdfDictionary encrypt, int revision, boolean encryptMetadata, boolean owner, int permissions) {
        this.key = key;
        this.owner = owner;
        this.permissions = permissions;
        this.streams = methodOf(encrypt, "StmF", revision);
        this.strings = methodOf(encrypt, "StrF", revision);
        this.embeddedFiles = revision >= 4 && encrypt.get("EFF") != null ? methodOf(encrypt, "EFF", revision) : streams;
        this.encryptMetadata = encryptMetadata;
    }

    /** The method of a crypt filter entry; an absent entry means Identity (no encryption). */
    private static Method methodOf(PdfDictionary encrypt, String entry, int revision) {
        if (revision < 4) {
            return Method.RC4;
        }
        String name = nameOf(encrypt.get(entry));
        if (name == null || name.equals("Identity")) {
            return Method.NONE;
        }
        PdfDictionary filter = encrypt.get("CF") instanceof PdfDictionary cf && cf.get(name) instanceof PdfDictionary found ? found : null;
        String method = nameOf(filter != null ? filter.get("CFM") : null);
        if ("None".equals(method)) {
            return Method.NONE;
        }
        if ("V2".equals(method)) {
            return Method.RC4;
        }
        if ("AESV2".equals(method)) {
            return Method.AES128;
        }
        if ("AESV3".equals(method)) {
            return Method.AES256;
        }
        return revision >= 5 ? Method.AES256 : Method.RC4;
    }

    /**
     * Derives the file key and verifies the password (user first, then owner).
     *
     * @throws UnsupportedFeatureException the encryption is not the standard handler or a supported revision
     * @throws DocumentValidationException the password is wrong or missing
     */
    public static PdfDecryptor open(PdfDictionary encrypt, PdfDictionary trailer, String password) {
        Objects.requireNonNull(encrypt, "encrypt");
        Objects.requireNonNull(trailer, "trailer");

        if (!"Standard".equals(nameOf(encrypt.get("Filter")))) {
            throw new UnsupportedFeatureException("Only the PDF standard security handler (/Filter /Standard) is supported.");
        }

        Long v = integer(encrypt.get("V"));
        Long r = integer(encrypt.get("R"));
        int version = (int) (v != null ? v : 0);
        int revision = (int) (r != null ? r : 2);
        if (version >= 5 || revision >= 5) {
            return openV5(encrypt, password, revision);
        }

        if (revision < 2 || revision > 4) {
            throw new UnsupportedFeatureException("The PDF encryption revision R" + revision + " is not supported (R2-R4 or V5/R5-R6).");
        }

        byte[] owner = bytes(encrypt.get("O"));
        byte[] user = bytes(encrypt.get("U"));
        if (owner == null || user == null || owner.length < 32 || user.length < 32) {
            throw new UnsupportedFeatureException("The PDF encryption dictionary is incomplete (/O or /U is missing).");
        }

        Long p = integer(encrypt.get("P"));
        int permissions = (int) (p != null ? p : -1);

        // AESV2 is always AES-128, whatever a /Length entry claims.
        int keyLength = revision >= 4 && usesAes128(encrypt) ? 16 : keyLength(encrypt, revision);
        boolean encryptMetadata = !(encrypt.get("EncryptMetadata") instanceof PdfBoolean flag && !flag.value());
        byte[] id = firstId(trailer);

        // Try the given password as user password, then as owner password.
        byte[] userKey = PdfStandardSecurity.computeEncryptionKey(PdfStandardSecurity.padPassword(password), owner, permissions, id, revision, keyLength,
                encryptMetadata);
        if (verify(userKey, user, id, revision)) {
            return new PdfDecryptor(userKey, encrypt, revision, encryptMetadata, false, permissions);
        }

        byte[] recovered = PdfStandardSecurity.recoverUserPassword(password != null ? password : "", owner, revision, keyLength);
        byte[] ownerKey = PdfStandardSecurity.computeEncryptionKey(recovered, owner, permissions, id, revision, keyLength, encryptMetadata);
        if (verify(ownerKey, user, id, revision)) {
            return new PdfDecryptor(ownerKey, encrypt, revision, encryptMetadata, true, permissions);
        }

        throw new DocumentValidationException(WRONG_PASSWORD);
    }

    /** Decrypts a string with the method of {@code /StrF}. */
    public byte[] decryptString(byte[] data, int objectNumber, int generation) {
        return decrypt(strings, data, objectNumber, generation);
    }

    /** Decrypts stream data with the method of {@code /StmF} or, for an embedded file, {@code /EFF}. */
    public byte[] decryptStream(PdfDictionary dictionary, byte[] data, int objectNumber, int generation) {
        Objects.requireNonNull(dictionary, "dictionary");
        String type = nameOf(dictionary.get("Type"));
        if (!encryptMetadata && "Metadata".equals(type)) {
            return data;
        }
        return decrypt("EmbeddedFile".equals(type) ? embeddedFiles : streams, data, objectNumber, generation);
    }

    /** Whether the file was opened with the owner password, which grants every right. */
    public boolean owner() {
        return owner;
    }

    /** The permission bits of {@code /P} (ISO 32000-1, table 22); all set when the file names none. */
    public int permissions() {
        return permissions;
    }

    /**
     * Encrypts a string of a new revision with the file's method (ADR-0052: an incremental update of an encrypted form):
     * AES with a random IV (AES-256 with the file key, AES-128 with the object key), else RC4 with the object key.
     */
    @Override
    public byte[] encrypt(byte[] data, int objectNumber) {
        return encrypt(strings, data, objectNumber);
    }

    /** Encrypts the data of a stream of a new revision with the method of {@code /StmF}. */
    @Override
    public byte[] encryptStream(byte[] data, int objectNumber) {
        return encrypt(streams, data, objectNumber);
    }

    private byte[] encrypt(Method method, byte[] data, int objectNumber) {
        switch (method) {
            case NONE:
                return data;
            case RC4:
                return PdfStandardSecurity.rc4(PdfStandardSecurity.computeObjectKey(key, objectNumber, 0, false), data);
            default:
                break;
        }
        byte[] iv = PdfCrypto.random(16);
        byte[] cipherKey = method == Method.AES256 ? key : PdfStandardSecurity.computeObjectKey(key, objectNumber, 0, true);
        return PdfCrypto.concat(iv, PdfCrypto.aes(Cipher.ENCRYPT_MODE, "CBC", "PKCS5Padding", cipherKey, iv, data));
    }

    private byte[] decrypt(Method method, byte[] data, int objectNumber, int generation) {
        Objects.requireNonNull(data, "data");
        return switch (method) {
            case NONE -> data;
            case AES256 -> aesCbcDecrypt(key, data);
            case AES128 -> aesCbcDecrypt(PdfStandardSecurity.computeObjectKey(key, objectNumber, generation, true), data);
            default -> PdfStandardSecurity.rc4(PdfStandardSecurity.computeObjectKey(key, objectNumber, generation, false), data);
        };
    }

    /** V5 (AES-256, R5/R6): the file key is stored encrypted in /UE (user) or /OE (owner). */
    private static PdfDecryptor openV5(PdfDictionary encrypt, String password, int revision) {
        if (revision < 5 || revision > 6) {
            throw new UnsupportedFeatureException("The PDF AES-256 revision R" + revision + " is not supported (R5/R6).");
        }

        byte[] owner = bytes(encrypt.get("O"));
        byte[] user = bytes(encrypt.get("U"));
        byte[] ownerEncrypted = bytes(encrypt.get("OE"));
        byte[] userEncrypted = bytes(encrypt.get("UE"));
        if (owner == null || user == null || ownerEncrypted == null || userEncrypted == null
                || owner.length < 48 || user.length < 48 || ownerEncrypted.length < 32 || userEncrypted.length < 32) {
            throw new UnsupportedFeatureException("The PDF AES-256 encryption dictionary is incomplete (/O, /U, /OE or /UE).");
        }

        boolean encryptMetadata = !(encrypt.get("EncryptMetadata") instanceof PdfBoolean flag && !flag.value());
        Long p = integer(encrypt.get("P"));
        int permissions = (int) (p != null ? p : -1);
        byte[] passwordBytes = PdfStandardSecurity.passwordBytes(password);

        // User password: validate against /U[0..32], recover the file key from /UE.
        if (Arrays.equals(Arrays.copyOf(hashV5(passwordBytes, PdfCrypto.slice(user, 32, 8), new byte[0], revision), 32), Arrays.copyOf(user, 32))) {
            byte[] intermediate = hashV5(passwordBytes, PdfCrypto.slice(user, 40, 8), new byte[0], revision);
            return new PdfDecryptor(aes256DecryptNoPad(intermediate, userEncrypted), encrypt, revision, encryptMetadata, false, permissions);
        }

        // Owner password: the hash input additionally binds the first 48 bytes of /U.
        byte[] userVector = Arrays.copyOf(user, 48);
        if (Arrays.equals(Arrays.copyOf(hashV5(passwordBytes, PdfCrypto.slice(owner, 32, 8), userVector, revision), 32), Arrays.copyOf(owner, 32))) {
            byte[] intermediate = hashV5(passwordBytes, PdfCrypto.slice(owner, 40, 8), userVector, revision);
            return new PdfDecryptor(aes256DecryptNoPad(intermediate, ownerEncrypted), encrypt, revision, encryptMetadata, true, permissions);
        }

        throw new DocumentValidationException(WRONG_PASSWORD);
    }

    /** Algorithm 2.A/2.B: hashes the password with the salt (R6 is hardened). */
    private static byte[] hashV5(byte[] password, byte[] salt, byte[] userVector, int revision) {
        return revision == 5 ? PdfCrypto.hash("SHA-256", password, salt, userVector) : PdfStandardSecurity.hashR6(password, salt, userVector);
    }

    private static byte[] aesCbcDecrypt(byte[] key, byte[] data) {
        if (data.length == 0) {
            return data;
        }
        if (data.length < 32 || data.length % 16 != 0) {
            throw new DocumentValidationException("PDF encrypted data is corrupted (invalid AES block length).");
        }
        byte[] plain = PdfCrypto.aes(Cipher.DECRYPT_MODE, "CBC", "NoPadding", key, Arrays.copyOf(data, 16), Arrays.copyOfRange(data, 16, data.length));

        // Some producers write no valid padding; the data is still usable, so the bytes are kept.
        int padding = plain[plain.length - 1] & 0xFF;
        if (padding >= 1 && padding <= 16) {
            for (int index = plain.length - padding; index < plain.length; index++) {
                if ((plain[index] & 0xFF) != padding) {
                    return plain;
                }
            }
            return Arrays.copyOf(plain, plain.length - padding);
        }
        return plain;
    }

    /** AES-256-CBC with a zero IV and no padding (decrypts the 32 key bytes of /UE and /OE). */
    private static byte[] aes256DecryptNoPad(byte[] key, byte[] data) {
        return PdfCrypto.aes(Cipher.DECRYPT_MODE, "CBC", "NoPadding", key, new byte[16], Arrays.copyOf(data, 32));
    }

    private static boolean verify(byte[] key, byte[] user, byte[] id, int revision) {
        byte[] computed = PdfStandardSecurity.computeUserEntry(key, id, revision);
        int length = revision == 2 ? 32 : 16;
        return Arrays.equals(Arrays.copyOf(computed, length), Arrays.copyOf(user, length));
    }

    private static int keyLength(PdfDictionary encrypt, int revision) {
        // For V>=4 the crypt-filter /Length is in bytes (5-16); the document /Length is in bits.
        if (revision >= 4 && encrypt.get("CF") instanceof PdfDictionary cf && nameOf(encrypt.get("StmF")) != null
                && cf.get(nameOf(encrypt.get("StmF"))) instanceof PdfDictionary filter && integer(filter.get("Length")) != null) {
            return Math.clamp(integer(filter.get("Length")), 5, 16);
        }
        Long length = integer(encrypt.get("Length"));
        return Math.clamp((int) (length != null ? length : 40) / 8, 5, 16);
    }

    private static boolean usesAes128(PdfDictionary encrypt) {
        return methodOf(encrypt, "StmF", 4) == Method.AES128 || methodOf(encrypt, "StrF", 4) == Method.AES128;
    }

    private static byte[] firstId(PdfDictionary trailer) {
        return trailer.get("ID") instanceof PdfArray array && !array.items().isEmpty() && array.items().get(0) instanceof PdfString id
                ? id.bytes() : new byte[0];
    }

    private static byte[] bytes(PdfValue value) {
        return value instanceof PdfString text ? text.bytes() : null;
    }

    private static Long integer(PdfValue value) {
        if (value instanceof PdfInteger integer) {
            return integer.value();
        }
        if (value instanceof PdfReal real && Math.abs(real.value() % 1) < 1e-9) {
            return (long) real.value();
        }
        return null;
    }

    private static String nameOf(PdfValue value) {
        return value instanceof PdfName name ? name.name() : null;
    }
}
