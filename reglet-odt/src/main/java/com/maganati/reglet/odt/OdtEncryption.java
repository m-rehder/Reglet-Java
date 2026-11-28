package com.maganati.reglet.odt;

import com.maganati.reglet.internal.ZipTimestamp;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * ODF 1.3 package encryption (OF-E05): per-file AES-256-CBC with a PBKDF2-derived key, a SHA-256 start key and a
 * SHA-256/1K checksum over the compressed plaintext (ODF 1.3 part 2, section 3.4 and the manifest elements in
 * section 4).
 */
final class OdtEncryption {
    static final String AES256_CBC = "http://www.w3.org/2001/04/xmlenc#aes256-cbc";
    static final String AES256_CBC_MANIFEST = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0#aes256-cbc";
    static final String PBKDF2 = "PBKDF2";
    static final String PBKDF2_URI = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0#pbkdf2";
    static final String SHA256 = "http://www.w3.org/2000/09/xmldsig#sha256";
    static final String SHA1 = "http://www.w3.org/2000/09/xmldsig#sha1";
    static final String SHA256_MANIFEST = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0#sha256";
    static final String SHA1_MANIFEST = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0#sha1";
    static final String SHA256_CHECKSUM = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0#sha256-1k";
    static final String SHA1_CHECKSUM = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0#sha1-1k";

    /** The highest PBKDF2 iteration count of one entry (LibreOffice writes 100,000). */
    static final int MAX_ITERATIONS = 1_000_000;

    /** The highest iteration count over all entries of a package (50 entries at the maximum). */
    static final long MAX_TOTAL_ITERATIONS = 50_000_000;

    private static final XNamespace MANIFEST = XNamespace.get(OdtNamespaces.MANIFEST);
    private static final SecureRandom RANDOM = new SecureRandom();

    /** The encryption parameters of one ODF file entry (part of the manifest). */
    record Info(String checksum, String checksumType, String iv, String salt, int iterations, int keySize, int startKeySize,
            String algorithm, String keyDerivation, String startKeyGeneration) {}

    /** An encrypted ODF part with the parameters the manifest has to carry. */
    record Encrypted(byte[] cipher, long plainSize, Info info) {}

    private OdtEncryption() {}

    /** Encrypts one part and returns the ciphertext with its manifest parameters. */
    static Encrypted encrypt(byte[] plain, OdtEncryptionOptions options) {
        byte[] compressed = compress(plain);
        String checksum = Base64.getEncoder().encodeToString(digest("SHA-256", compressed, Math.min(1024, compressed.length)));
        byte[] salt = new byte[16];
        byte[] iv = new byte[16];
        RANDOM.nextBytes(salt);
        RANDOM.nextBytes(iv);
        byte[] startKey = startKey(options.password(), SHA256);
        byte[] key = pbkdf2Sha1(startKey, salt, options.iterationCount(), 32);
        byte[] cipher;
        try {
            cipher = transform(Cipher.ENCRYPT_MODE, compressed, key, iv);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        Info info = new Info(checksum, SHA256_CHECKSUM, Base64.getEncoder().encodeToString(iv), Base64.getEncoder().encodeToString(salt),
                options.iterationCount(), 32, startKey.length, AES256_CBC, PBKDF2, SHA256);
        return new Encrypted(cipher, plain.length, info);
    }

    /**
     * Decrypts one part and verifies its checksum.
     *
     * @throws DocumentValidationException the parameters are unsupported or the password is wrong
     */
    static byte[] decrypt(byte[] cipher, XElement encryptionData, String password) {
        Info info = parseInfo(encryptionData);
        if (!info.algorithm().equals(AES256_CBC) && !info.algorithm().equals(AES256_CBC_MANIFEST)) {
            throw new DocumentValidationException("ODT encryption algorithm '" + info.algorithm() + "' is not supported.");
        }

        if (!info.keyDerivation().equals(PBKDF2) && !info.keyDerivation().equals(PBKDF2_URI)) {
            throw new DocumentValidationException("ODT key derivation '" + info.keyDerivation() + "' is not supported.");
        }

        byte[] startKey = startKey(password, info.startKeyGeneration());
        byte[] salt;
        byte[] iv;
        byte[] expected;
        try {
            salt = Base64.getDecoder().decode(info.salt());
            iv = Base64.getDecoder().decode(info.iv());
            expected = Base64.getDecoder().decode(info.checksum());
        } catch (IllegalArgumentException exception) {
            throw new DocumentValidationException("The ODT encryption data is malformed.", exception);
        }
        if (info.startKeySize() > 0 && startKey.length > info.startKeySize()) {
            startKey = Arrays.copyOf(startKey, info.startKeySize());
        }

        byte[] key = pbkdf2Sha1(startKey, salt, info.iterations(), info.keySize());
        byte[] compressed;
        try {
            compressed = transform(Cipher.DECRYPT_MODE, cipher, key, iv);
        } catch (GeneralSecurityException exception) {
            throw new DocumentValidationException("The ODT password is wrong or the file is damaged.", exception);
        } catch (IllegalArgumentException exception) {
            throw new DocumentValidationException("The ODT encryption data is malformed.", exception);
        }
        int head = Math.min(1024, compressed.length);
        byte[] actual = switch (info.checksumType()) {
            case SHA256_CHECKSUM -> digest("SHA-256", compressed, head);
            case SHA1_CHECKSUM, "SHA1/1K" -> digest("SHA-1", compressed, head);
            default -> throw new DocumentValidationException("ODT checksum type '" + info.checksumType() + "' is not supported.");
        };
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new DocumentValidationException("The ODT password is wrong or the file is damaged.");
        }

        return decompress(compressed);
    }

    /**
     * Returns the decrypted package, or {@code null} when the package is not encrypted. The manifest is rewritten
     * without encryption data, so the reader and the preserved source see a plain ODF package.
     *
     * @throws DocumentValidationException a password is required or wrong
     */
    static byte[] tryDecryptPackage(byte[] source, String password) throws IOException {
        ZipReader archive = new ZipReader(source);
        ZipReader.Entry manifestEntry = archive.entry("META-INF/manifest.xml");
        if (manifestEntry == null) {
            return null;
        }

        XDocument manifest;
        try (InputStream stream = ReaderGuard.openBounded(manifestEntry)) {
            manifest = ReaderGuard.loadXml(stream);
        }

        Map<String, XElement> encrypted = new HashMap<>();
        for (XElement entry : manifest.descendants(MANIFEST.name("file-entry"))) {
            String name = entry.attributeValue(MANIFEST.name("full-path"));
            XElement data = entry.element(MANIFEST.name("encryption-data"));
            if (name != null && data != null) {
                encrypted.put(name, data);
            }
        }

        if (encrypted.isEmpty()) {
            return null;
        }

        // The manifest sets the PBKDF2 cost of every entry: bound the total before deriving any key.
        long total = 0;
        for (XElement data : encrypted.values()) {
            total += parseInfo(data).iterations();
        }
        if (total > MAX_TOTAL_ITERATIONS) {
            throw new DocumentValidationException("The ODT key derivation exceeds " + MAX_TOTAL_ITERATIONS + " iterations in total.");
        }

        if (password == null || password.isEmpty()) {
            throw new DocumentValidationException("The ODT file is encrypted; a password is required.");
        }

        for (XElement entry : manifest.descendants(MANIFEST.name("file-entry"))) {
            for (XElement data : entry.elements(MANIFEST.name("encryption-data"))) {
                data.remove();
            }
            XAttribute size = entry.attribute(MANIFEST.name("size"));
            if (size != null) {
                size.remove();
            }
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream target = new ZipOutputStream(output)) {
            ZipReader.Entry mime = archive.entry("mimetype");
            if (mime != null) {
                writeEntry(target, "mimetype", readEntry(mime), false);
            }

            ByteArrayOutputStream manifestStream = new ByteArrayOutputStream();
            manifest.save(manifestStream);
            writeEntry(target, "META-INF/manifest.xml", manifestStream.toByteArray(), true);

            long decoded = 0;
            for (ZipReader.Entry entry : archive.entries()) {
                if (entry.fullName().equals("mimetype") || entry.fullName().equals("META-INF/manifest.xml")) {
                    continue;
                }

                XElement info = encrypted.get(entry.fullName());
                byte[] data = info != null ? decrypt(readEntry(entry), info, password) : readEntry(entry);
                decoded += data.length;
                ReaderGuard.checkDecodedLength(decoded, "The decrypted ODT package");
                writeEntry(target, entry.fullName(), data, true);
            }
        }

        return output.toByteArray();
    }

    static Info parseInfo(XElement data) {
        XElement algorithm = data.element(MANIFEST.name("algorithm"));
        XElement derivation = data.element(MANIFEST.name("key-derivation"));
        XElement startKey = data.element(MANIFEST.name("start-key-generation"));

        // Both values come from the file and size the work: the iterations the CPU time, the key size an allocation.
        int iterations = intAttribute(derivation, "iteration-count", 1024);
        if (iterations < 1 || iterations > MAX_ITERATIONS) {
            throw new DocumentValidationException("The ODT iteration count must be between 1 and " + MAX_ITERATIONS + ".");
        }

        int keySize = intAttribute(derivation, "key-size", 32);
        if (keySize < 1 || keySize > 64) {
            throw new DocumentValidationException("The ODT key size is invalid.");
        }

        return new Info(
                orDefault(data.attributeValue(MANIFEST.name("checksum")), ""),
                orDefault(data.attributeValue(MANIFEST.name("checksum-type")), SHA256_CHECKSUM),
                orDefault(attribute(algorithm, "initialisation-vector"), ""),
                orDefault(attribute(derivation, "salt"), ""),
                iterations,
                keySize,
                intAttribute(startKey, "key-size", 0),
                orDefault(attribute(algorithm, "algorithm-name"), AES256_CBC),
                orDefault(attribute(derivation, "key-derivation-name"), PBKDF2),
                orDefault(attribute(startKey, "start-key-generation-name"), SHA256));
    }

    private static String attribute(XElement element, String name) {
        return element == null ? null : element.attributeValue(MANIFEST.name(name));
    }

    private static String orDefault(String value, String fallback) {
        return value != null ? value : fallback;
    }

    /** {@code (int?)attribute}: XmlConvert.ToInt32 trims whitespace; a malformed number is a validation error. */
    private static int intAttribute(XElement element, String name, int fallback) {
        String value = attribute(element, name);
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException exception) {
            throw new DocumentValidationException("The ODT encryption data is malformed.", exception);
        }
    }

    private static byte[] startKey(String password, String algorithm) {
        byte[] bytes = password.getBytes(StandardCharsets.UTF_8);
        return switch (algorithm) {
            case SHA256, SHA256_MANIFEST -> digest("SHA-256", bytes, bytes.length);
            case SHA1, SHA1_MANIFEST -> digest("SHA-1", bytes, bytes.length);
            default -> throw new DocumentValidationException("ODT start-key algorithm '" + algorithm + "' is not supported.");
        };
    }

    private static byte[] digest(String algorithm, byte[] data, int length) {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            digest.update(data, 0, length);
            return digest.digest();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** PBKDF2-HMAC-SHA1 over a binary password (the JDK's PBEKeySpec only takes characters). */
    static byte[] pbkdf2Sha1(byte[] password, byte[] salt, int iterations, int length) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            // The start key is a SHA hash, never empty (SecretKeySpec refuses an empty key).
            mac.init(new SecretKeySpec(password, "HmacSHA1"));
            byte[] result = new byte[length];
            int blocks = (length + 19) / 20;
            for (int block = 1; block <= blocks; block++) {
                mac.update(salt);
                mac.update(new byte[] {(byte) (block >>> 24), (byte) (block >>> 16), (byte) (block >>> 8), (byte) block});
                byte[] u = mac.doFinal();
                byte[] t = u.clone();
                for (int i = 1; i < iterations; i++) {
                    u = mac.doFinal(u);
                    for (int j = 0; j < t.length; j++) {
                        t[j] ^= u[j];
                    }
                }
                int offset = (block - 1) * 20;
                System.arraycopy(t, 0, result, offset, Math.min(20, length - offset));
            }
            return result;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] transform(int mode, byte[] data, byte[] key, byte[] iv) throws GeneralSecurityException {
        Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
        aes.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return aes.doFinal(data);
    }

    private static byte[] compress(byte[] data) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        try (DeflaterOutputStream deflate = new DeflaterOutputStream(output, deflater)) {
            deflate.write(data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            deflater.end();
        }
        return output.toByteArray();
    }

    // A decrypted part is inflated like any package part: bounded, and damaged data is a validation error.
    private static byte[] decompress(byte[] data) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[81920];
        Inflater inflater = new Inflater(true);
        try (InputStream inflate = new InflaterInputStream(new ByteArrayInputStream(data), inflater)) {
            int read;
            while ((read = inflate.read(buffer)) > 0) {
                output.write(buffer, 0, read);
                ReaderGuard.checkDecodedLength(output.size(), "A decrypted ODT part");
            }
        } catch (IOException exception) {
            throw new DocumentValidationException("A decrypted ODT part is damaged.", exception);
        } finally {
            inflater.end();
        }
        return output.toByteArray();
    }

    private static byte[] readEntry(ZipReader.Entry entry) throws IOException {
        return ReaderGuard.readBoundedBytes(entry, ReaderGuard.MAX_DECODED_BYTES);
    }

    private static void writeEntry(ZipOutputStream archive, String name, byte[] data, boolean compress) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTimeLocal(ZipTimestamp.FIXED);
        if (!compress) {
            CRC32 crc = new CRC32();
            crc.update(data);
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(data.length);
            entry.setCompressedSize(data.length);
            entry.setCrc(crc.getValue());
        }
        archive.putNextEntry(entry);
        archive.write(data);
        archive.closeEntry();
    }
}
