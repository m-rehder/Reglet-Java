package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.pdf.internal.PdfCrypto;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Builds and reads the RFC 3161 time-stamp structures of a B-T signature (OF-E03). */
final class PdfTimestamp {
    private static final SecureRandom RANDOM = new SecureRandom();

    private PdfTimestamp() {}

    /** The DER of a {@code TimeStampReq} for the given signature value. */
    static byte[] buildRequest(byte[] signature, String policy) {
        Objects.requireNonNull(signature, "signature");
        byte[] imprint = PdfDer.sequence(PdfDer.sequence(PdfDer.oid(PdfCms.SHA256_OID), PdfDer.nullValue()), PdfDer.octetString(PdfCrypto.sha256(signature)));
        List<byte[]> elements = new ArrayList<>(List.of(PdfDer.integer(1), imprint));
        if (policy != null && !policy.isEmpty()) {
            elements.add(PdfDer.oid(policy));
        }
        // A nonce protects against replaying an old token.
        elements.add(PdfDer.integer(RANDOM.nextInt(1, Integer.MAX_VALUE)));
        // certReq: the token should carry the certificate of the TSA.
        elements.add(PdfDer.tlv(0x01, new byte[] {(byte) 0xFF}));
        return PdfDer.sequence(elements.toArray(byte[][]::new));
    }

    /** Reads the {@code TimeStampResp} and returns the DER of its {@code TimeStampToken}. */
    static byte[] readToken(byte[] response) {
        Objects.requireNonNull(response, "response");
        int[] outer = readElement(response, 0, response.length);
        if (outer[0] != 0x30) {
            throw new DocumentValidationException("The time-stamp response is not a SEQUENCE.");
        }
        int[] status = readElement(response, outer[2], outer[3]);
        if (status[0] != 0x30) {
            throw new DocumentValidationException("The time-stamp response has no status.");
        }
        int[] value = readElement(response, status[2], status[3]);
        int valueLength = value[3] - value[2];
        if (value[0] != 0x02 || valueLength < 1 || valueLength > 8) {
            throw new DocumentValidationException("The time-stamp response has no status value.");
        }
        long code = 0;
        for (int index = value[2]; index < value[3]; index++) {
            code = (code << 8) | (response[index] & 0xFF);
        }
        if (code != 0 && code != 1) {
            throw new DocumentValidationException("The time-stamp authority refused the request (status " + code + ").");
        }
        if (status[3] >= outer[3]) {
            throw new DocumentValidationException("The time-stamp response carries no token.");
        }
        int[] token = readElement(response, status[3], outer[3]);
        if (token[0] != 0x30) {
            throw new DocumentValidationException("The time-stamp token is not a SEQUENCE.");
        }
        return Arrays.copyOfRange(response, token[1], token[3]);
    }

    /** The CMS attribute that carries the token in the SignerInfo (RFC 3161). */
    static byte[] timestampAttribute(byte[] token) {
        return PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.9.16.2.14"), PdfDer.setOf(List.of(token)));
    }

    /** One DER element (definite length): {tag, start, content start, content end}. */
    private static int[] readElement(byte[] buffer, int offset, int end) {
        if (offset >= end) {
            throw new DocumentValidationException("The time-stamp structure ends unexpectedly.");
        }
        int tag = buffer[offset] & 0xFF;
        int position = offset + 1;
        if (position >= end) {
            throw new DocumentValidationException("The time-stamp structure has no length.");
        }
        int length = buffer[position++] & 0xFF;
        if ((length & 0x80) != 0) {
            int bytes = length & 0x7F;
            if (bytes == 0 || bytes > 4 || position + bytes > end) {
                throw new DocumentValidationException("The time-stamp structure has an invalid length.");
            }
            int longLength = 0;
            for (int index = 0; index < bytes; index++) {
                longLength = (longLength << 8) | (buffer[position++] & 0xFF);
            }
            length = longLength;
        }
        if (length < 0 || position + length > end) {
            throw new DocumentValidationException("The time-stamp structure is truncated.");
        }
        return new int[] {tag, offset, position, position + length};
    }
}
