package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of PdfSignatureReaderChecks: verification of signatures, timestamps and trust. */
class PdfSignatureReaderTest {
    private static final String SHA256 = "2.16.840.1.101.3.4.2.1";
    private static final Duration DAY = Duration.ofDays(1);

    private static byte[] sign(TestCertificates.Signer signer, boolean pades, PdfTimestampOptions timestamp) throws IOException {
        PdfSignatureOptions signature = new PdfSignatureOptions(signer.certificate(), signer.key()).withName("Tester").withReason("Automated test").withPades(pades)
                .withTimestamp(timestamp);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(new PortableDocument(new DocumentMetadata().withTitle("Signed"), new Section(new Paragraph(new TextRun("The content of the signed document.")))),
                buffer, PdfWriteOptions.DEFAULT.withSignature(signature));
        return buffer.toByteArray();
    }

    private static PdfSignatureInfo single(List<PdfSignatureInfo> signatures) {
        assertEquals(1, signatures.size());
        return signatures.get(0);
    }

    private static boolean recent(OffsetDateTime time) {
        return time != null && Math.abs(Duration.between(time.toInstant(), Instant.now()).toMinutes()) < 5;
    }

    private static int indexOf(byte[] haystack, String needle) {
        return new String(haystack, StandardCharsets.ISO_8859_1).indexOf(needle);
    }

    @Test
    void readsValidAndPadesSignatures() throws IOException {
        TestCertificates.Signer signer = TestCertificates.create("Reglet Reader Test");
        PdfSignatureInfo signature = single(PdfSignatureReader.read(sign(signer, false, null)));
        assertTrue(signature.isValid(), signature.problems().toString());
        assertFalse(signature.isDocumentTimestamp());
        assertEquals(signer.certificate(), signature.certificate());
        assertTrue(signature.coversWholeFile() && "Tester".equals(signature.signerName()) && "Automated test".equals(signature.reason()));
        assertTrue(recent(signature.signingTime()), "the signing time is read");
        assertNull(signature.isTrusted(), "without trusted roots the trust stays open");
        PdfSignatureInfo pades = single(PdfSignatureReader.read(sign(TestCertificates.create("Reglet Reader PAdES"), true, null)));
        assertTrue(pades.isValid(), pades.problems().toString());
        assertEquals("ETSI.CAdES.detached", pades.subFilter());
        ByteArrayOutputStream unsigned = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(PortableDocument.create().paragraph("x").build(), unsigned);
        assertTrue(PdfSignatureReader.read(unsigned.toByteArray()).isEmpty(), "a PDF without a signature yields no entries");
    }

    @Test
    void detectsChanges() throws IOException {
        byte[] bytes = sign(TestCertificates.create("Reglet Reader Tamper"), false, null);
        int index = indexOf(bytes, "Signed");
        assertTrue(index > 0);
        bytes[index] = 'X';
        PdfSignatureInfo changed = single(PdfSignatureReader.read(bytes));
        assertFalse(changed.isValid());
        assertTrue(changed.problems().stream().anyMatch(problem -> problem.contains("changed")), changed.problems().toString());
        byte[] value = sign(TestCertificates.create("Reglet Reader Value"), false, null);
        int contents = indexOf(value, "/Contents <") + "/Contents <".length();
        int last = new String(value, StandardCharsets.ISO_8859_1).indexOf('>', contents) - 1;
        while (value[last] == '0') {
            last--;
        }
        value[last] = value[last] == '1' ? (byte) '2' : (byte) '1';
        assertFalse(single(PdfSignatureReader.read(value)).isValid(), "a changed signature value does not verify");
    }

    @Test
    void checksSignatureTimestamps() throws IOException {
        TestCertificates.Signer authority = TestCertificates.create("Reglet Test TSA");
        PdfSignatureInfo baseline = single(PdfSignatureReader.read(sign(TestCertificates.create("Reglet Reader B-T"), true, authority(authority, null, null))));
        assertTrue(baseline.isValid(), baseline.problems().toString());
        assertTrue(recent(baseline.timestampTime()), "the time of the token is read");
        byte[] other = sha256(new byte[] {1, 2, 3});
        PdfSignatureInfo wrong = single(PdfSignatureReader.read(sign(TestCertificates.create("Reglet Reader B-T other"), true, authority(authority, other, null))));
        assertFalse(wrong.isValid());
        assertTrue(wrong.problems().stream().anyMatch(problem -> problem.contains("imprint")), wrong.problems().toString());
    }

    @Test
    void checksDocumentTimestamp() throws IOException {
        TestCertificates.Signer authority = TestCertificates.create("Reglet Test TSA");
        byte[] signed = sign(TestCertificates.create("Reglet Reader DocTS"), true, null);
        ByteArrayOutputStream stamped = new ByteArrayOutputStream();
        PdfDocumentTimestamp.add(new ByteArrayInputStream(signed), stamped, authority(authority, null, null));
        List<PdfSignatureInfo> signatures = PdfSignatureReader.read(stamped.toByteArray());
        assertEquals(2, signatures.size());
        PdfSignatureInfo original = signatures.stream().filter(item -> !item.isDocumentTimestamp()).findFirst().orElseThrow();
        PdfSignatureInfo stamp = signatures.stream().filter(PdfSignatureInfo::isDocumentTimestamp).findFirst().orElseThrow();
        assertTrue(original.isValid() && !original.coversWholeFile(), original.problems().toString());
        assertTrue(stamp.isValid() && stamp.coversWholeFile(), stamp.problems().toString());
        assertNotNull(stamp.timestampTime());
        assertEquals(authority.certificate(), stamp.certificate());
        byte[] tampered = stamped.toByteArray();
        tampered[indexOf(tampered, "Signed")] = 'X';
        assertFalse(PdfSignatureReader.read(tampered).stream().filter(PdfSignatureInfo::isDocumentTimestamp).findFirst().orElseThrow().isValid(), "a changed file breaks the timestamp");
    }

    @Test
    void judgesTrustOnlyWithRoots() throws IOException {
        TestCertificates.Signer signer = TestCertificates.create("Reglet Reader Trust");
        TestCertificates.Signer stranger = TestCertificates.create("Reglet Reader Stranger");
        byte[] bytes = sign(signer, false, null);
        PdfSignatureInfo trusted = single(PdfSignatureReader.read(bytes, new PdfSignatureReadOptions().withTrustedRoots(List.of(signer.certificate()))));
        assertEquals(Boolean.TRUE, trusted.isTrusted(), trusted.chainProblems().toString());
        PdfSignatureInfo untrusted = single(PdfSignatureReader.read(bytes, new PdfSignatureReadOptions().withTrustedRoots(List.of(stranger.certificate()))));
        assertTrue(Boolean.FALSE.equals(untrusted.isTrusted()) && untrusted.isValid(), "another root does not trust it, the signature stays valid");
    }

    @Test
    void trustsATimestampOnlyFromATrustedAuthority() throws IOException {
        Instant now = Instant.now();
        TestCertificates.Signer expired = TestCertificates.create("Reglet Expired Signer", now.minus(DAY.multipliedBy(30)), now.minus(DAY.multipliedBy(5)));
        TestCertificates.Signer authority = TestCertificates.create("Reglet Self-Made TSA", now.minus(DAY.multipliedBy(60)), now.plus(DAY.multipliedBy(30)));
        byte[] bytes = sign(expired, true, authority(authority, null, now.minus(DAY.multipliedBy(10))));
        PdfSignatureInfo foreign = single(PdfSignatureReader.read(bytes, new PdfSignatureReadOptions().withTrustedRoots(List.of(expired.certificate()))));
        assertEquals(Boolean.FALSE, foreign.isTrusted(), "an untrusted authority does not move the check date");
        assertTrue(foreign.chainProblems().stream().anyMatch(problem -> problem.contains("time-stamp authority")), foreign.chainProblems().toString());
        PdfSignatureInfo trusted = single(PdfSignatureReader.read(bytes, new PdfSignatureReadOptions().withTrustedRoots(List.of(expired.certificate(), authority.certificate()))));
        assertEquals(Boolean.TRUE, trusted.isTrusted(), trusted.chainProblems().toString());
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** A time-stamp authority that signs the requested imprint (or another one) at the given time. */
    private static PdfTimestampOptions authority(TestCertificates.Signer certificate, byte[] imprintOverride, Instant time) {
        return new PdfTimestampOptions().withResponder(request -> {
            byte[] imprint = DerNode.parse(request, 0, request.length).children().get(1).raw();
            String generalized = DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").withZone(ZoneOffset.UTC).format(time != null ? time : Instant.now());
            byte[] info = PdfDer.sequence(PdfDer.integer(1), PdfDer.oid("1.2.3.4.1"),
                    imprintOverride == null ? imprint : PdfDer.sequence(PdfDer.sequence(PdfDer.oid(SHA256), PdfDer.nullValue()), PdfDer.octetString(imprintOverride)),
                    PdfDer.integer(42), PdfDer.tlv(0x18, generalized.getBytes(StandardCharsets.US_ASCII)));
            return PdfDer.sequence(PdfDer.sequence(PdfDer.integer(0)), token(certificate, info));
        });
    }

    private static byte[] token(TestCertificates.Signer certificate, byte[] tstInfo) {
        try {
            byte[] attributes = PdfDer.setOf(List.of(
                    PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.9.3"), PdfDer.setOf(List.of(PdfDer.oid("1.2.840.113549.1.9.16.1.4")))),
                    PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.9.4"), PdfDer.setOf(List.of(PdfDer.octetString(sha256(tstInfo)))))));
            Signature rsa = Signature.getInstance("SHA256withRSA");
            rsa.initSign(certificate.key());
            rsa.update(attributes);
            byte[] signerInfo = PdfDer.sequence(PdfDer.integer(1),
                    PdfDer.sequence(certificate.certificate().getIssuerX500Principal().getEncoded(), PdfDer.tlv(0x02, certificate.certificate().getSerialNumber().toByteArray())),
                    PdfDer.sequence(PdfDer.oid(SHA256), PdfDer.nullValue()), PdfDer.context(0, true, PdfDer.contentOf(attributes)),
                    PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.1.1"), PdfDer.nullValue()), PdfDer.octetString(rsa.sign()));
            byte[] signedData = PdfDer.sequence(PdfDer.integer(3), PdfDer.setOf(List.of(PdfDer.sequence(PdfDer.oid(SHA256), PdfDer.nullValue()))),
                    PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.9.16.1.4"), PdfDer.context(0, true, PdfDer.octetString(tstInfo))),
                    PdfDer.context(0, true, certificate.certificate().getEncoded()), PdfDer.setOf(List.of(signerInfo)));
            return PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.7.2"), PdfDer.context(0, true, signedData));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
