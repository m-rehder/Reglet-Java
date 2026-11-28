package com.maganati.reglet.odt;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/** The ODT half of MalformedInputChecks.KeyDerivationCostIsBounded on the package-private OdtEncryption. */
class OdtMalformedInputTest {
    private static final XNamespace MANIFEST = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:manifest:1.0");

    private static XElement data(int iterations, int keySize) {
        return new XElement(MANIFEST.name("encryption-data"), new XElement(MANIFEST.name("key-derivation"),
                new XAttribute(MANIFEST.name("iteration-count"), iterations), new XAttribute(MANIFEST.name("key-size"), keySize)));
    }

    @Test
    void keyDerivationCostIsBounded() throws IOException {
        assertThrows(DocumentValidationException.class, () -> OdtEncryption.parseInfo(data(2_000_000_000, 32)), "An iteration count above 1,000,000 is rejected.");
        assertThrows(DocumentValidationException.class, () -> OdtEncryption.parseInfo(data(1000, Integer.MAX_VALUE)), "A huge key size is rejected.");

        // Each entry within the limit, but sixty of them: the total is bounded before any key is derived.
        XElement manifest = new XElement(MANIFEST.name("manifest"));
        for (int index = 0; index < 60; index++) {
            manifest.add(new XElement(MANIFEST.name("file-entry"), new XAttribute(MANIFEST.name("full-path"), "part" + index + ".xml"),
                    data(OdtEncryption.MAX_ITERATIONS, 32)));
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry("META-INF/manifest.xml"));
            zip.write(manifest.toString().getBytes(StandardCharsets.UTF_8));
        }
        DocumentValidationException exception = assertThrows(DocumentValidationException.class, () -> OdtEncryption.tryDecryptPackage(buffer.toByteArray(), "pw"));
        assertTrue(exception.getMessage().contains("in total"), exception.getMessage());
    }
}
