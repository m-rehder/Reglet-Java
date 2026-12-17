package com.maganati.reglet.docx;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.CompoundFile;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The ECMA-376 agile encryption of a DOCX package (OF-E01): the package is wrapped in a compound file whose
 * {@code EncryptionInfo} stream holds the XML descriptor and whose {@code EncryptedPackage} stream holds the
 * AES-256-CBC encrypted package in 4 KB segments (MS-OFFCRYPTO 2.3.4.10–2.3.4.15, hard-wired to AES-256/SHA-512).
 */
final class DocxAgileEncryption {
    private static final int SEGMENT_LENGTH = 4096;
    private static final int SALT_SIZE = 16;
    private static final int BLOCK_SIZE = 16;
    private static final int KEY_BITS = 256;
    private static final int HASH_SIZE = 64;

    /** The highest spin count MS-OFFCRYPTO allows (2.3.4.11); the file sets it, so it must be bounded. */
    static final int MAX_SPIN_COUNT = 10_000_000;
    private static final String CIPHER_ALGORITHM = "AES";
    private static final String HASH_ALGORITHM = "SHA512";

    private static final byte[] VERIFIER_HASH_INPUT_BLOCK_KEY = bytes(0xFE, 0xA7, 0xD2, 0x76, 0x3B, 0x4B, 0x9E, 0x79);
    private static final byte[] VERIFIER_HASH_VALUE_BLOCK_KEY = bytes(0xD7, 0xAA, 0x0F, 0x6D, 0x30, 0x61, 0x34, 0x4E);
    private static final byte[] KEY_VALUE_BLOCK_KEY = bytes(0x14, 0x6E, 0x0B, 0xE7, 0xAB, 0xAC, 0xD0, 0xD6);
    private static final byte[] DATA_INTEGRITY_KEY_BLOCK_KEY = bytes(0x5F, 0xB2, 0xAD, 0x01, 0x0C, 0xB9, 0xE1, 0xF6);
    private static final byte[] DATA_INTEGRITY_VALUE_BLOCK_KEY = bytes(0xA0, 0x67, 0x7F, 0x02, 0xB2, 0x2C, 0x84, 0x33);

    private static final XNamespace ENCRYPTION = XNamespace.get("http://schemas.microsoft.com/office/2006/encryption");
    private static final XNamespace PASSWORD = XNamespace.get("http://schemas.microsoft.com/office/2006/keyEncryptor/password");

    private static final SecureRandom RANDOM = new SecureRandom();

    private DocxAgileEncryption() {}

    private static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = (byte) values[i];
        }
        return result;
    }

    private static byte[] random(int length) {
        byte[] result = new byte[length];
        RANDOM.nextBytes(result);
        return result;
    }

    /** Encrypts the plaintext package and writes the compound file to {@code output}. */
    static void encrypt(byte[] pkg, DocxEncryptionOptions options, OutputStream output) throws IOException {
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(output, "output");
        Cancellation.check();

        byte[] passwordSalt = random(SALT_SIZE);
        byte[] keySalt = random(SALT_SIZE);
        byte[] iterated = iteratePassword(options.password().getBytes(StandardCharsets.UTF_16LE), passwordSalt, options.spinCount());

        // The verifier proves the password: a random input, its hash and the key itself are encrypted with keys derived
        // from the iterated hash.
        byte[] verifierInput = random(SALT_SIZE);
        byte[] encryptedVerifierInput = aes(Cipher.ENCRYPT_MODE, verifierInput, deriveKey(iterated, VERIFIER_HASH_INPUT_BLOCK_KEY), passwordSalt);
        byte[] verifierHash = sha512(verifierInput);
        byte[] encryptedVerifierHash = aes(Cipher.ENCRYPT_MODE, verifierHash, deriveKey(iterated, VERIFIER_HASH_VALUE_BLOCK_KEY), passwordSalt);

        // The intermediate key encrypts the package; it is random and normalised with 0x36.
        byte[] secretKey = normalize(random(SALT_SIZE), KEY_BITS / 8);
        byte[] encryptedKeyValue = aes(Cipher.ENCRYPT_MODE, secretKey, deriveKey(iterated, KEY_VALUE_BLOCK_KEY), passwordSalt);

        // The package: an 8-byte size, then segments of 4 KB, each with its own IV.
        ByteArrayOutputStream payload = new ByteArrayOutputStream(pkg.length + 8);
        byte[] size = new byte[8];
        CompoundFile.writeUInt32(size, 0, pkg.length & 0xFFFFFFFFL);
        payload.write(size);
        for (int index = 0; (long) index * SEGMENT_LENGTH < Math.max(1, pkg.length); index++) {
            Cancellation.check();
            int offset = index * SEGMENT_LENGTH;
            int count = Math.min(SEGMENT_LENGTH, pkg.length - offset);
            byte[] segment = Arrays.copyOfRange(pkg, offset, offset + count);
            payload.write(encryptSegment(segment, secretKey, keySalt, index));
        }

        byte[] encryptedPayload = payload.toByteArray();

        // The integrity values: the HMAC key and the HMAC of the encrypted package.
        byte[] hmacKey = random(HASH_SIZE);
        byte[] encryptedHmacKey = aes(Cipher.ENCRYPT_MODE, hmacKey, secretKey, blockIv(keySalt, DATA_INTEGRITY_KEY_BLOCK_KEY));
        byte[] hmacValue = hmac(hmacKey, encryptedPayload);
        byte[] encryptedHmacValue = aes(Cipher.ENCRYPT_MODE, hmacValue, secretKey, blockIv(keySalt, DATA_INTEGRITY_VALUE_BLOCK_KEY));

        byte[] info = encryptionInfo(options, passwordSalt, keySalt, encryptedVerifierInput, encryptedVerifierHash, encryptedKeyValue,
                encryptedHmacKey, encryptedHmacValue);

        CompoundFile.write(List.of(new CompoundFile.Stream("EncryptionInfo", info), new CompoundFile.Stream("EncryptedPackage", encryptedPayload)), output);
    }

    /**
     * Decrypts the compound file and returns the plaintext package. A wrong password and a modified payload are rejected.
     *
     * @throws DocumentValidationException the container, the password or the integrity check failed
     */
    static byte[] decrypt(byte[] compoundFile, String password) {
        byte[] info = CompoundFile.read(compoundFile, "EncryptionInfo");
        if (info == null) {
            throw new DocumentValidationException("The encrypted DOCX has no encryption information.");
        }
        byte[] encryptedPayload = CompoundFile.read(compoundFile, "EncryptedPackage");
        if (encryptedPayload == null) {
            throw new DocumentValidationException("The encrypted DOCX has no encrypted package.");
        }

        // The stream starts with version 4.4 (two 16-bit numbers) and the flags (8 bytes in total); the XML follows.
        if (info.length < 9 || CompoundFile.readUInt16(info, 0) != 4 || CompoundFile.readUInt16(info, 2) != 4 || CompoundFile.readUInt32(info, 4) != 0x40) {
            throw new DocumentValidationException("The DOCX uses an encryption format other than ECMA-376 agile encryption.");
        }

        Descriptor descriptor = parseDescriptor(new String(info, 8, info.length - 8, StandardCharsets.UTF_8));
        byte[] iterated = iteratePassword(password.getBytes(StandardCharsets.UTF_16LE), descriptor.passwordSalt(), descriptor.spinCount());

        // The verifier: the hash of the decrypted input must equal the decrypted hash value.
        byte[] verifierInput = aes(Cipher.DECRYPT_MODE, descriptor.encryptedVerifierHashInput(), deriveKey(iterated, VERIFIER_HASH_INPUT_BLOCK_KEY), descriptor.passwordSalt());
        byte[] expectedHash = aes(Cipher.DECRYPT_MODE, descriptor.encryptedVerifierHashValue(), deriveKey(iterated, VERIFIER_HASH_VALUE_BLOCK_KEY), descriptor.passwordSalt());
        if (expectedHash.length < HASH_SIZE || !Arrays.equals(sha512(verifierInput), 0, HASH_SIZE, expectedHash, 0, HASH_SIZE)) {
            throw new DocumentValidationException("The password of the encrypted DOCX is wrong.");
        }

        byte[] secretKey = aes(Cipher.DECRYPT_MODE, descriptor.encryptedKeyValue(), deriveKey(iterated, KEY_VALUE_BLOCK_KEY), descriptor.passwordSalt());

        if (encryptedPayload.length < 8) {
            throw new DocumentValidationException("The encrypted DOCX package is truncated.");
        }
        long totalSize = CompoundFile.readUInt32(encryptedPayload, 0) | (CompoundFile.readUInt32(encryptedPayload, 4) << 32);
        if (totalSize < 0 || totalSize > Integer.MAX_VALUE) {
            throw new DocumentValidationException("The encrypted DOCX states an invalid package size.");
        }

        byte[] pkg = new byte[(int) totalSize];
        int written = 0;
        int offset = 8;
        int segment = 0;
        while (written < totalSize && offset < encryptedPayload.length) {
            int count = Math.min(SEGMENT_LENGTH, encryptedPayload.length - offset);
            byte[] decrypted = aes(Cipher.DECRYPT_MODE, Arrays.copyOfRange(encryptedPayload, offset, offset + count), secretKey, segmentIv(descriptor.keySalt(), segment));
            int take = (int) Math.min(decrypted.length, totalSize - written);
            System.arraycopy(decrypted, 0, pkg, written, take);
            written += take;
            offset += count;
            segment++;
        }

        if (written != totalSize) {
            throw new DocumentValidationException("The encrypted DOCX package is truncated.");
        }

        // Integrity: the HMAC of the encrypted payload must match the stored value.
        byte[] hmacKey = aes(Cipher.DECRYPT_MODE, descriptor.encryptedHmacKey(), secretKey, blockIv(descriptor.keySalt(), DATA_INTEGRITY_KEY_BLOCK_KEY));
        byte[] hmacValue = aes(Cipher.DECRYPT_MODE, descriptor.encryptedHmacValue(), secretKey, blockIv(descriptor.keySalt(), DATA_INTEGRITY_VALUE_BLOCK_KEY));
        if (hmacValue.length < HASH_SIZE || !Arrays.equals(hmac(hmacKey, encryptedPayload), 0, HASH_SIZE, hmacValue, 0, HASH_SIZE)) {
            throw new DocumentValidationException("The encrypted DOCX was modified (the integrity check failed).");
        }

        return pkg;
    }

    /** Whether the data is a compound file that may hold an encrypted DOCX. */
    static boolean isEncrypted(byte[] data) {
        return CompoundFile.isCompoundFile(data);
    }

    record Descriptor(int spinCount, byte[] passwordSalt, byte[] keySalt, byte[] encryptedVerifierHashInput, byte[] encryptedVerifierHashValue,
            byte[] encryptedKeyValue, byte[] encryptedHmacKey, byte[] encryptedHmacValue) {}

    private static XElement first(XDocument document, XName name, String missing) {
        List<XElement> found = document.root() != null ? document.root().descendantsAndSelf(name) : List.of();
        if (found.isEmpty()) {
            throw new DocumentValidationException(missing);
        }
        return found.get(0);
    }

    static Descriptor parseDescriptor(String xml) {
        XDocument document;
        try {
            document = ReaderGuard.parseXml(xml);
        } catch (XmlException exception) {
            throw new DocumentValidationException("The encryption information of the DOCX is not valid XML.", exception);
        }

        XElement keyData = first(document, ENCRYPTION.name("keyData"), "The encryption information has no key data.");
        XElement encryptedKey = first(document, PASSWORD.name("encryptedKey"), "The encryption information has no password key.");
        XElement integrity = first(document, ENCRYPTION.name("dataIntegrity"), "The encryption information has no integrity data.");

        if (!CIPHER_ALGORITHM.equals(keyData.attributeValue(XName.of("cipherAlgorithm")))
                || !HASH_ALGORITHM.equals(keyData.attributeValue(XName.of("hashAlgorithm")))
                || !Integer.toString(KEY_BITS).equals(keyData.attributeValue(XName.of("keyBits")))) {
            throw new DocumentValidationException("The DOCX is encrypted with an algorithm other than AES-256/SHA-512; only the agile default is supported.");
        }

        Integer spin = parseInt(encryptedKey.attributeValue(XName.of("spinCount")));
        int spinCount;
        if (spin != null && spin >= 0) {
            if (spin > MAX_SPIN_COUNT) {
                throw new DocumentValidationException("The DOCX spin count exceeds " + MAX_SPIN_COUNT + ".");
            }
            spinCount = spin;
        } else {
            spinCount = 100000;
        }

        return new Descriptor(spinCount,
                base64Value(encryptedKey, "saltValue"),
                base64Value(keyData, "saltValue"),
                base64Value(encryptedKey, "encryptedVerifierHashInput"),
                base64Value(encryptedKey, "encryptedVerifierHashValue"),
                base64Value(encryptedKey, "encryptedKeyValue"),
                base64Value(integrity, "encryptedHmacKey"),
                base64Value(integrity, "encryptedHmacValue"));
    }

    /** {@code int.TryParse(text, out _)} with the current (invariant) culture: optional sign and surrounding white space. */
    private static Integer parseInt(String text) {
        if (text == null) {
            return null;
        }
        try {
            return Integer.parseInt(text.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static byte[] base64Value(XElement element, String name) {
        String text = element.attributeValue(XName.of(name));
        if (text == null) {
            throw new DocumentValidationException("The encryption information has no '" + name + "'.");
        }
        try {
            return Base64.getMimeDecoder().decode(text);
        } catch (IllegalArgumentException exception) {
            throw new DocumentValidationException("The encryption information has an invalid '" + name + "'.", exception);
        }
    }

    /** The iterated SHA-512 hash of the password (MS-OFFCRYPTO 2.3.4.11). */
    private static byte[] iteratePassword(byte[] password, byte[] salt, int spinCount) {
        MessageDigest sha = DocxPasswordHash.sha512();
        sha.update(salt);
        sha.update(password);
        byte[] hash = sha.digest();
        byte[] buffer = new byte[4 + hash.length];
        System.arraycopy(hash, 0, buffer, 4, hash.length);
        for (int index = 0; index < spinCount; index++) {
            CompoundFile.writeUInt32(buffer, 0, index);
            hash = sha.digest(buffer);
            System.arraycopy(hash, 0, buffer, 4, hash.length);
        }
        return hash;
    }

    private static byte[] sha512(byte[]... parts) {
        MessageDigest sha = DocxPasswordHash.sha512();
        for (byte[] part : parts) {
            sha.update(part);
        }
        return sha.digest();
    }

    /** The key of a block key: the iterated hash plus the block key, truncated. */
    private static byte[] deriveKey(byte[] iterated, byte[] blockKey) {
        return Arrays.copyOf(sha512(iterated, blockKey), KEY_BITS / 8);
    }

    /** The IV of a segment: the hash of the salt and the little-endian segment number. */
    private static byte[] segmentIv(byte[] salt, int segment) {
        byte[] index = new byte[4];
        CompoundFile.writeUInt32(index, 0, segment);
        return Arrays.copyOf(sha512(salt, index), BLOCK_SIZE);
    }

    /** The IV of an integrity value: the hash of the salt and the block key. */
    private static byte[] blockIv(byte[] salt, byte[] blockKey) {
        return Arrays.copyOf(sha512(salt, blockKey), BLOCK_SIZE);
    }

    private static byte[] encryptSegment(byte[] segment, byte[] key, byte[] salt, int index) {
        byte[] padded = normalize(segment, (segment.length + BLOCK_SIZE - 1) / BLOCK_SIZE * BLOCK_SIZE);
        return aes(Cipher.ENCRYPT_MODE, padded, key, segmentIv(salt, index));
    }

    /** AES-CBC without padding; the caller pads or trims the data. */
    private static byte[] aes(int mode, byte[] data, byte[] key, byte[] iv) {
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException exception) {
            throw new DocumentValidationException("The encrypted DOCX cannot be processed: " + exception.getMessage(), exception);
        }
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(key, "HmacSHA512"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Grows the data to the given length, filling with 0x36. */
    private static byte[] normalize(byte[] data, int length) {
        if (data.length == length) {
            return data;
        }
        byte[] result = new byte[length];
        Arrays.fill(result, (byte) 0x36);
        System.arraycopy(data, 0, result, 0, Math.min(data.length, length));
        return result;
    }

    private static byte[] encryptionInfo(DocxEncryptionOptions options, byte[] passwordSalt, byte[] keySalt, byte[] encryptedVerifierInput,
            byte[] encryptedVerifierHash, byte[] encryptedKeyValue, byte[] encryptedHmacKey, byte[] encryptedHmacValue) {
        Base64.Encoder base64 = Base64.getEncoder();
        XElement root = new XElement(ENCRYPTION.name("encryption"),
                new XAttribute(XNamespace.XMLNS.name("p"), PASSWORD.uri()),
                new XElement(ENCRYPTION.name("keyData"),
                        new XAttribute(XName.of("saltSize"), SALT_SIZE),
                        new XAttribute(XName.of("blockSize"), BLOCK_SIZE),
                        new XAttribute(XName.of("keyBits"), KEY_BITS),
                        new XAttribute(XName.of("hashSize"), HASH_SIZE),
                        new XAttribute(XName.of("cipherAlgorithm"), CIPHER_ALGORITHM),
                        new XAttribute(XName.of("cipherChaining"), "ChainingModeCBC"),
                        new XAttribute(XName.of("hashAlgorithm"), HASH_ALGORITHM),
                        new XAttribute(XName.of("saltValue"), base64.encodeToString(keySalt))),
                new XElement(ENCRYPTION.name("dataIntegrity"),
                        new XAttribute(XName.of("encryptedHmacKey"), base64.encodeToString(encryptedHmacKey)),
                        new XAttribute(XName.of("encryptedHmacValue"), base64.encodeToString(encryptedHmacValue))),
                new XElement(ENCRYPTION.name("keyEncryptors"),
                        new XElement(ENCRYPTION.name("keyEncryptor"),
                                new XAttribute(XName.of("uri"), PASSWORD.uri()),
                                new XElement(PASSWORD.name("encryptedKey"),
                                        new XAttribute(XName.of("spinCount"), options.spinCount()),
                                        new XAttribute(XName.of("saltSize"), SALT_SIZE),
                                        new XAttribute(XName.of("blockSize"), BLOCK_SIZE),
                                        new XAttribute(XName.of("keyBits"), KEY_BITS),
                                        new XAttribute(XName.of("hashSize"), HASH_SIZE),
                                        new XAttribute(XName.of("cipherAlgorithm"), CIPHER_ALGORITHM),
                                        new XAttribute(XName.of("cipherChaining"), "ChainingModeCBC"),
                                        new XAttribute(XName.of("hashAlgorithm"), HASH_ALGORITHM),
                                        new XAttribute(XName.of("saltValue"), base64.encodeToString(passwordSalt)),
                                        new XAttribute(XName.of("encryptedVerifierHashInput"), base64.encodeToString(encryptedVerifierInput)),
                                        new XAttribute(XName.of("encryptedVerifierHashValue"), base64.encodeToString(encryptedVerifierHash)),
                                        new XAttribute(XName.of("encryptedKeyValue"), base64.encodeToString(encryptedKeyValue))))));

        byte[] xmlBytes = root.toString().getBytes(StandardCharsets.UTF_8);
        // Version 4.4 (two 16-bit numbers) and the agile flag, 8 bytes in total (as POI and msoffcrypto expect).
        byte[] result = new byte[8 + xmlBytes.length];
        CompoundFile.writeUInt16(result, 0, 4);
        CompoundFile.writeUInt16(result, 2, 4);
        CompoundFile.writeUInt32(result, 4, 0x40);
        System.arraycopy(xmlBytes, 0, result, 8, xmlBytes.length);
        return result;
    }
}
