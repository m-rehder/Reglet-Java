package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.pdf.PdfPermissions;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Objects;
import javax.crypto.Cipher;

/**
 * The PDF standard security handler. {@link #create} writes revision 6 with AES-256-CBC (ISO 32000-2, 7.6.4:
 * {@code /V 5 /R 6 /CFM /AESV3}): a random 256-bit file key, the {@code /U}/{@code /UE} and {@code /O}/{@code /OE}
 * entries from the hardened SHA-2 hash (Algorithm 2.B) and the encrypted {@code /Perms}. The older revisions (RC4,
 * AES-128 with the MD5-based key of Algorithm 2) are only derived for reading.
 */
public final class PdfStandardSecurity implements PdfEncryptor {
    /** The 32-byte padding string of ISO 32000-1, Algorithm 2, step (a). */
    private static final byte[] PADDING = {
        0x28, (byte) 0xBF, 0x4E, 0x5E, 0x4E, 0x75, (byte) 0x8A, 0x41, 0x64, 0x00, 0x4E, 0x56, (byte) 0xFF, (byte) 0xFA, 0x01, 0x08,
        0x2E, 0x2E, 0x00, (byte) 0xB6, (byte) 0xD0, 0x68, 0x3E, (byte) 0x80, 0x2F, 0x0C, (byte) 0xA9, (byte) 0xFE, 0x64, 0x53, 0x69, 0x7A,
    };

    /** The AESV2 key-mixing suffix of Algorithm 1 ({@code "sAlT"}). */
    private static final byte[] AES_SALT = "sAlT".getBytes(StandardCharsets.US_ASCII);

    private final byte[] key;
    /** The 48-byte {@code /O} entry (hash, validation salt, key salt). */
    public final byte[] o;
    /** The 48-byte {@code /U} entry (hash, validation salt, key salt). */
    public final byte[] u;
    /** The 32-byte {@code /OE} entry: the file key encrypted with the owner password. */
    public final byte[] oe;
    /** The 32-byte {@code /UE} entry: the file key encrypted with the user password. */
    public final byte[] ue;
    /** The 16-byte {@code /Perms} entry: the permissions encrypted with the file key. */
    public final byte[] perms;
    /** The signed 32-bit {@code /P} value. */
    public final int permissions;

    private PdfStandardSecurity(byte[] key, byte[] owner, byte[] user, byte[] ownerKey, byte[] userKey, byte[] perms, int permissions) {
        this.key = key;
        this.o = owner;
        this.u = user;
        this.oe = ownerKey;
        this.ue = userKey;
        this.perms = perms;
        this.permissions = permissions;
    }

    /** Creates the handler (revision 6, AES-256) from the passwords. */
    public static PdfStandardSecurity create(String userPassword, String ownerPassword, PdfPermissions permissions) {
        byte[] user = passwordBytes(userPassword);
        // Without an owner password of its own, anyone who can open the file would have full rights.
        byte[] owner = ownerPassword == null || ownerPassword.isEmpty() ? PdfCrypto.random(32) : passwordBytes(ownerPassword);
        int permissionBits = toPermissionBits(permissions);
        byte[] fileKey = PdfCrypto.random(32);

        // Algorithm 8: /U and /UE.
        byte[] userValidationSalt = PdfCrypto.random(8);
        byte[] userKeySalt = PdfCrypto.random(8);
        byte[] userEntry = PdfCrypto.concat(hashR6(user, userValidationSalt, new byte[0]), userValidationSalt, userKeySalt);
        byte[] userKey = aes256EncryptNoPad(hashR6(user, userKeySalt, new byte[0]), fileKey);

        // Algorithm 9: /O and /OE bind the complete /U entry.
        byte[] ownerValidationSalt = PdfCrypto.random(8);
        byte[] ownerKeySalt = PdfCrypto.random(8);
        byte[] ownerEntry = PdfCrypto.concat(hashR6(owner, ownerValidationSalt, userEntry), ownerValidationSalt, ownerKeySalt);
        byte[] ownerKey = aes256EncryptNoPad(hashR6(owner, ownerKeySalt, userEntry), fileKey);

        // Algorithm 10: /Perms = AES-256-ECB(P (4 bytes LE), 0xFFFFFFFF, 'T', "adb", 4 random bytes).
        byte[] perms = new byte[16];
        writeLittleEndian(permissionBits, perms, 0);
        Arrays.fill(perms, 4, 8, (byte) 0xFF);
        perms[8] = 'T';
        perms[9] = 'a';
        perms[10] = 'd';
        perms[11] = 'b';
        System.arraycopy(PdfCrypto.random(4), 0, perms, 12, 4);
        perms = PdfCrypto.aes(Cipher.ENCRYPT_MODE, "ECB", "NoPadding", fileKey, null, perms);

        return new PdfStandardSecurity(fileKey, ownerEntry, userEntry, ownerKey, userKey, perms, permissionBits);
    }

    /**
     * The password as UTF-8, at most 127 bytes (ISO 32000-2, 7.6.4.3.2), after the mapping and normalization of
     * SASLprep (RFC 4013) so that it matches other producers.
     *
     * @throws DocumentValidationException the password is not valid Unicode
     */
    public static byte[] passwordBytes(String password) {
        StringBuilder mapped = new StringBuilder();
        for (char character : (password != null ? password : "").toCharArray()) {
            if (!isMappedToNothing(character)) {
                mapped.append(isNonAsciiSpace(character) ? ' ' : character);
            }
        }
        String text = mapped.toString();
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            boolean paired = Character.isHighSurrogate(c) ? index + 1 < text.length() && Character.isLowSurrogate(text.charAt(++index))
                    : !Character.isLowSurrogate(c);
            if (!paired) {
                // string.Normalize throws on an unpaired surrogate.
                throw new DocumentValidationException("The PDF password is not valid Unicode.");
            }
        }
        byte[] bytes = Normalizer.normalize(text, Normalizer.Form.NFKC).getBytes(StandardCharsets.UTF_8);
        return bytes.length > 127 ? Arrays.copyOf(bytes, 127) : bytes;
    }

    // RFC 3454, tables B.1 and C.1.2.
    private static boolean isMappedToNothing(char c) {
        return c == '­' || c == '͏' || c == '᠆' || (c >= '᠋' && c <= '᠍') || (c >= '​' && c <= '‍')
                || c == '⁠' || (c >= '︀' && c <= '️') || c == '﻿';
    }

    private static boolean isNonAsciiSpace(char c) {
        return c == ' ' || c == ' ' || (c >= ' ' && c <= ' ') || c == ' ' || c == ' ' || c == '　';
    }

    /** Algorithm 2.B (R6): the hardened hash of a password with salt and user vector. */
    public static byte[] hashR6(byte[] password, byte[] salt, byte[] userVector) {
        return algorithm2B(PdfCrypto.hash("SHA-256", password, salt, userVector), password, userVector);
    }

    /** Algorithm 2.B (R6): iterated SHA-256/384/512 with AES-128-CBC, at least 64 rounds. */
    public static byte[] algorithm2B(byte[] initial, byte[] password, byte[] userVector) {
        byte[] key = initial;
        int round = 0;
        byte[] encrypted;
        do {
            byte[] k1 = new byte[64 * (password.length + key.length + userVector.length)];
            int position = 0;
            for (int repetition = 0; repetition < 64; repetition++) {
                System.arraycopy(password, 0, k1, position, password.length);
                position += password.length;
                System.arraycopy(key, 0, k1, position, key.length);
                position += key.length;
                System.arraycopy(userVector, 0, k1, position, userVector.length);
                position += userVector.length;
            }

            encrypted = PdfCrypto.aes(Cipher.ENCRYPT_MODE, "CBC", "NoPadding", Arrays.copyOf(key, 16), PdfCrypto.slice(key, 16, 16), k1);
            int sum = 0;
            for (int index = 0; index < 16; index++) {
                sum += encrypted[index] & 0xFF;
            }
            key = switch (sum % 3) {
                case 0 -> PdfCrypto.hash("SHA-256", encrypted);
                case 1 -> PdfCrypto.hash("SHA-384", encrypted);
                default -> PdfCrypto.hash("SHA-512", encrypted);
            };
            round++;
        } while (round < 64 || (encrypted[encrypted.length - 1] & 0xFF) > round - 32);

        return Arrays.copyOf(key, 32);
    }

    private static byte[] aes256EncryptNoPad(byte[] key, byte[] data) {
        return PdfCrypto.aes(Cipher.ENCRYPT_MODE, "CBC", "NoPadding", key, new byte[16], data);
    }

    /** Encrypts a stream (as a string: AESV3 has one method for both). */
    @Override
    public byte[] encryptStream(byte[] data, int objectNumber) {
        return encrypt(data, objectNumber);
    }

    /** Encrypts a string or stream: AES-256-CBC with the file key and a random IV (AESV3). */
    @Override
    public byte[] encrypt(byte[] data, int objectNumber) {
        Objects.requireNonNull(data, "data");
        byte[] iv = PdfCrypto.random(16);
        return PdfCrypto.concat(iv, PdfCrypto.aes(Cipher.ENCRYPT_MODE, "CBC", "PKCS5Padding", key, iv, data));
    }

    /** Maps the flags onto the bits of the {@code /P} entry (reserved bits stay set). */
    public static int toPermissionBits(PdfPermissions permissions) {
        // Bits 3-32 are set (all allowed); bits 1-2 are reserved and stay 0.
        int value = 0xFFFFFFFC;
        PdfPermissions[] flags = {PdfPermissions.PRINT, PdfPermissions.MODIFY_CONTENTS, PdfPermissions.COPY, PdfPermissions.ANNOTATE,
            PdfPermissions.FILL_FORMS, PdfPermissions.EXTRACT_FOR_ACCESSIBILITY, PdfPermissions.ASSEMBLE, PdfPermissions.PRINT_HIGH_QUALITY};
        for (PdfPermissions flag : flags) {
            if (!permissions.has(flag)) {
                value &= ~flag.bits();
            }
        }
        return value;
    }

    /** Algorithm 2 (step a): pads or truncates a password to the 32-byte padding string. */
    public static byte[] padPassword(String password) {
        // R2-R4 passwords are PDFDocEncoded; a password outside that encoding cannot match.
        byte[] bytes = PdfTextString.encodePdfDoc(password != null ? password : "");
        if (bytes == null) {
            throw new DocumentValidationException(PdfDecryptor.WRONG_PASSWORD);
        }
        byte[] padded = new byte[32];
        int count = Math.min(bytes.length, 32);
        System.arraycopy(bytes, 0, padded, 0, count);
        System.arraycopy(PADDING, 0, padded, count, 32 - count);
        return padded;
    }

    /** Algorithm 3: computes the {@code /O} entry. */
    public static byte[] computeOwnerEntry(String ownerPassword, String userPassword, int revision, int keyLength) {
        byte[] digest = PdfCrypto.md5(padPassword(ownerPassword));
        if (revision >= 3) {
            for (int i = 0; i < 50; i++) {
                digest = PdfCrypto.md5(digest);
            }
        }
        byte[] rc4Key = Arrays.copyOf(digest, keyLength);
        byte[] result = rc4(rc4Key, padPassword(userPassword));
        if (revision >= 3) {
            for (int i = 1; i <= 19; i++) {
                result = rc4(xorKey(rc4Key, (byte) i), result);
            }
        }
        return result;
    }

    /** Algorithm 2: derives the file encryption key from the padded user password. */
    public static byte[] computeEncryptionKey(byte[] paddedUserPassword, byte[] ownerEntry, int permissions, byte[] id, int revision, int keyLength,
            boolean encryptMetadata) {
        // Step (e): for R>=4 with /EncryptMetadata false, append 0xFFFFFFFF.
        int extra = revision >= 4 && !encryptMetadata ? 4 : 0;
        byte[] input = new byte[paddedUserPassword.length + ownerEntry.length + 4 + id.length + extra];
        System.arraycopy(paddedUserPassword, 0, input, 0, paddedUserPassword.length);
        System.arraycopy(ownerEntry, 0, input, paddedUserPassword.length, ownerEntry.length);
        writeLittleEndian(permissions, input, paddedUserPassword.length + ownerEntry.length);
        System.arraycopy(id, 0, input, paddedUserPassword.length + ownerEntry.length + 4, id.length);
        if (extra == 4) {
            Arrays.fill(input, input.length - 4, input.length, (byte) 0xFF);
        }

        byte[] digest = PdfCrypto.md5(input);
        if (revision >= 3) {
            for (int i = 0; i < 50; i++) {
                digest = PdfCrypto.md5(Arrays.copyOf(digest, keyLength));
            }
        }
        return Arrays.copyOf(digest, keyLength);
    }

    /** Algorithms 4 and 5: computes the {@code /U} entry (always 32 bytes). */
    public static byte[] computeUserEntry(byte[] key, byte[] id, int revision) {
        byte[] result = new byte[32];
        if (revision == 2) {
            System.arraycopy(rc4(key, PADDING), 0, result, 0, 32);
            return result;
        }
        byte[] digest = rc4(key, PdfCrypto.md5(PdfCrypto.concat(PADDING, id)));
        for (int i = 1; i <= 19; i++) {
            digest = rc4(xorKey(key, (byte) i), digest);
        }
        System.arraycopy(digest, 0, result, 0, digest.length);
        return result;
    }

    /** Algorithm 1: derives the per-object key; the result is truncated to {@code min(n+5, 16)} bytes. */
    public static byte[] computeObjectKey(byte[] fileKey, int objectNumber, int generation, boolean aes) {
        byte[] input = new byte[fileKey.length + 5 + (aes ? 4 : 0)];
        System.arraycopy(fileKey, 0, input, 0, fileKey.length);
        input[fileKey.length] = (byte) objectNumber;
        input[fileKey.length + 1] = (byte) (objectNumber >> 8);
        input[fileKey.length + 2] = (byte) (objectNumber >> 16);
        input[fileKey.length + 3] = (byte) generation;
        input[fileKey.length + 4] = (byte) (generation >> 8);
        if (aes) {
            System.arraycopy(AES_SALT, 0, input, fileKey.length + 5, 4);
        }
        return Arrays.copyOf(PdfCrypto.md5(input), Math.min(fileKey.length + 5, 16));
    }

    /** Algorithm 7: recovers the padded user password from {@code /O}. */
    public static byte[] recoverUserPassword(String ownerPassword, byte[] ownerEntry, int revision, int keyLength) {
        byte[] digest = PdfCrypto.md5(padPassword(ownerPassword));
        if (revision >= 3) {
            for (int i = 0; i < 50; i++) {
                digest = PdfCrypto.md5(digest);
            }
        }
        byte[] rc4Key = Arrays.copyOf(digest, keyLength);
        byte[] result = Arrays.copyOf(ownerEntry, Math.min(ownerEntry.length, 32));
        if (revision == 2) {
            return rc4(rc4Key, result);
        }
        for (int i = 19; i >= 1; i--) {
            result = rc4(xorKey(rc4Key, (byte) i), result);
        }
        return rc4(rc4Key, result);
    }

    /** RC4 (symmetric): the same call encrypts and decrypts. */
    public static byte[] rc4(byte[] key, byte[] data) {
        int[] state = new int[256];
        for (int i = 0; i < 256; i++) {
            state[i] = i;
        }
        int j = 0;
        for (int i = 0; i < 256; i++) {
            j = (j + state[i] + (key[i % key.length] & 0xFF)) & 0xFF;
            int swap = state[i];
            state[i] = state[j];
            state[j] = swap;
        }
        byte[] result = new byte[data.length];
        int a = 0;
        int b = 0;
        for (int i = 0; i < data.length; i++) {
            a = (a + 1) & 0xFF;
            b = (b + state[a]) & 0xFF;
            int swap = state[a];
            state[a] = state[b];
            state[b] = swap;
            result[i] = (byte) (data[i] ^ state[(state[a] + state[b]) & 0xFF]);
        }
        return result;
    }

    public static byte[] xorKey(byte[] key, byte value) {
        byte[] result = new byte[key.length];
        for (int i = 0; i < key.length; i++) {
            result[i] = (byte) (key[i] ^ value);
        }
        return result;
    }

    private static void writeLittleEndian(int value, byte[] destination, int offset) {
        destination[offset] = (byte) value;
        destination[offset + 1] = (byte) (value >> 8);
        destination[offset + 2] = (byte) (value >> 16);
        destination[offset + 3] = (byte) (value >> 24);
    }
}
