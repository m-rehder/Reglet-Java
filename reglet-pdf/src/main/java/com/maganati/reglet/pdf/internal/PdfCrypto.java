package com.maganati.reglet.pdf.internal;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** The hash and AES primitives the security handlers use (C# {@code SHA256.HashData}, {@code Aes.EncryptCbc} …). */
public final class PdfCrypto {
    public static final SecureRandom RANDOM = new SecureRandom();

    private PdfCrypto() {}

    public static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    public static byte[] hash(String algorithm, byte[]... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            for (byte[] part : parts) {
                digest.update(part);
            }
            return digest.digest();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] md5(byte[] data) {
        return hash("MD5", data);
    }

    public static byte[] sha256(byte[] data) {
        return hash("SHA-256", data);
    }

    /** AES with the given mode ("CBC" or "ECB") and padding ("NoPadding" or "PKCS5Padding"); iv is null for ECB. */
    public static byte[] aes(int mode, String chaining, String padding, byte[] key, byte[] iv, byte[] data) {
        try {
            Cipher cipher = Cipher.getInstance("AES/" + chaining + "/" + padding);
            if (iv == null) {
                cipher.init(mode, new SecretKeySpec(key, "AES"));
            } else {
                cipher.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            }
            return cipher.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] concat(byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) {
            length += part.length;
        }
        byte[] result = new byte[length];
        int position = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, result, position, part.length);
            position += part.length;
        }
        return result;
    }

    public static byte[] slice(byte[] data, int start, int length) {
        return Arrays.copyOfRange(data, start, start + length);
    }
}
