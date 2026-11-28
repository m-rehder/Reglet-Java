package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.pdf.PdfDocumentTimestamp;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfSignatureOptions;
import com.maganati.reglet.pdf.PdfTimestampOptions;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Port of PdfSignatureValidatorChecks (OF-E04): the signature conformance check with an independent validator. Set
 * {@code REGLET_PYHANKO} to a Python interpreter with pyHanko; the test then runs a local time-stamp authority and validates
 * the B-T and the document-timestamp output. Without it the test is skipped, as in C#.
 */
class PdfSignatureValidatorTest {
    private static final String TSA_SCRIPT = """
            import sys
            from asn1crypto import keys, tsp, x509 as asn1x509
            from cryptography import x509 as pyca
            from cryptography.hazmat.primitives import hashes, serialization
            from cryptography.hazmat.primitives.asymmetric import rsa
            from cryptography.x509.oid import NameOID
            from pyhanko.sign.timestamps import dummy_client
            import datetime, os

            base = os.path.dirname(os.path.abspath(__file__))
            cert_path = os.path.join(base, 'tsa-cert.der')
            key_path = os.path.join(base, 'tsa-key.pem')
            if not (os.path.exists(cert_path) and os.path.exists(key_path)):
                key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
                name = pyca.Name([pyca.NameAttribute(NameOID.COMMON_NAME, 'Reglet Test TSA')])
                now = datetime.datetime.now(datetime.timezone.utc)
                cert = (pyca.CertificateBuilder().subject_name(name).issuer_name(name)
                        .public_key(key.public_key()).serial_number(pyca.random_serial_number())
                        .not_valid_before(now - datetime.timedelta(days=1))
                        .not_valid_after(now + datetime.timedelta(days=3650))
                        .add_extension(pyca.BasicConstraints(ca=True, path_length=None), critical=True)
                        .add_extension(pyca.ExtendedKeyUsage([pyca.oid.ExtendedKeyUsageOID.TIME_STAMPING]), critical=True)
                        .sign(key, hashes.SHA256()))
                open(cert_path, 'wb').write(cert.public_bytes(serialization.Encoding.DER))
                open(key_path, 'wb').write(key.private_bytes(
                    serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))

            request = tsp.TimeStampReq.load(sys.stdin.buffer.read())
            cert = asn1x509.Certificate.load(open(cert_path, 'rb').read())
            private_key = serialization.load_pem_private_key(open(key_path, 'rb').read(), None)
            key = keys.PrivateKeyInfo.load(private_key.private_bytes(
                serialization.Encoding.DER, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
            stamp = dummy_client.DummyTimeStamper(cert, key).request_tsa_response(request)
            sys.stdout.buffer.write(stamp.dump())

            """;

    private static final String VERIFY_SCRIPT = """
            import os, sys
            from asn1crypto import x509 as asn1x509
            from pyhanko.pdf_utils.reader import PdfFileReader
            from pyhanko.sign.validation import validate_pdf_signature, validate_pdf_timestamp
            from pyhanko_certvalidator import ValidationContext

            base = os.path.dirname(os.path.abspath(__file__))
            tsa = asn1x509.Certificate.load(open(os.path.join(base, 'tsa-cert.der'), 'rb').read())

            with open(sys.argv[1], 'rb') as handle:
                reader = PdfFileReader(handle)
                for signature in reader.embedded_signatures:
                    ctx = ValidationContext(trust_roots=[signature.signer_cert, tsa])
                    if signature.sig_object.get('/Type') == '/DocTimeStamp':
                        status = validate_pdf_timestamp(signature, validation_context=ctx)
                        print('timestamp', signature.field_name, status.summary())
                        if not status.intact:
                            sys.exit('document timestamp is not intact')
                        continue

                    status = validate_pdf_signature(
                        signature, signer_validation_context=ctx, ts_validation_context=ctx)
                    print('signature', signature.field_name, status.summary())
                    if not status.intact:
                        sys.exit('signature is not intact')
                    expected = os.environ.get('EXPECT_TIMESTAMP') == '1'
                    if expected and status.timestamp_validity is None:
                        sys.exit('the timestamp token is missing')
                    if expected and not status.timestamp_validity.intact:
                        sys.exit('the timestamp token is not intact')

            """;

    @TempDir
    Path folder;

    @Test
    void validatesWithPyHankoWhenConfigured() throws Exception {
        String python = System.getenv("REGLET_PYHANKO");
        Assumptions.assumeTrue(python != null && Files.isRegularFile(Path.of(python)), "REGLET_PYHANKO is not set");
        Path tsaScript = Files.writeString(folder.resolve("tsa.py"), TSA_SCRIPT);
        Path verifyScript = Files.writeString(folder.resolve("verify.py"), VERIFY_SCRIPT);
        UnaryOperator<byte[]> responder = payload -> {
            try {
                Process process = new ProcessBuilder(python, tsaScript.toString()).start();
                process.getOutputStream().write(payload);
                process.getOutputStream().close();
                byte[] output = process.getInputStream().readAllBytes();
                String errors = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
                if (process.waitFor() != 0) {
                    throw new IllegalStateException("The TSA failed: " + errors);
                }
                return output;
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
        };
        // B-T: the signature carries a real RFC 3161 token.
        PdfSignatureOptions signature = new PdfSignatureOptions(Internals.certificate(), Internals.key()).withPades(true)
                .withTimestamp(new PdfTimestampOptions().withResponder(responder));
        PortableDocument document = new PortableDocument(new DocumentMetadata().withTitle("Validation"), new Section(new Paragraph(new TextRun("Content for the signature check."))));
        ByteArrayOutputStream signed = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, signed, PdfWriteOptions.DEFAULT.withSignature(signature));
        validate(python, verifyScript, signed.toByteArray());
        // Document timestamp: a second revision with a /DocTimeStamp field.
        ByteArrayOutputStream stamped = new ByteArrayOutputStream();
        PdfDocumentTimestamp.add(new ByteArrayInputStream(signed.toByteArray()), stamped, new PdfTimestampOptions().withResponder(responder));
        validate(python, verifyScript, stamped.toByteArray());
    }

    private void validate(String python, Path script, byte[] pdf) throws Exception {
        Path path = Files.write(folder.resolve("document.pdf"), pdf);
        ProcessBuilder builder = new ProcessBuilder(python, script.toString(), path.toString());
        builder.environment().put("EXPECT_TIMESTAMP", "1");
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        String errors = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), "pyHanko rejected the signature: " + output + " " + errors);
        assertTrue(output.contains("INTACT"), "the validator reports an intact signature: " + output);
        Files.delete(path);
    }
}
