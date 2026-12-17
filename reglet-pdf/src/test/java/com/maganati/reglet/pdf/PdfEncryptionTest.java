package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfStandardSecurity;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/** Port of PdfEncryptionChecks: the standard security handler (AES-256 R6 writing, R4 reading). The R6 fixture is encryption/aes256-r6.pdf (not in parity/, which ValidationParityTest scans). */
class PdfEncryptionTest {
    private static byte[] write(String text, String user, String owner, PdfPermissions permissions) throws IOException {
        PortableDocument document = PortableDocument.create().metadata("SecretTitle", null).paragraph(text).build();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withEncryption(new PdfEncryptionOptions().withUserPassword(user).withOwnerPassword(owner)
                .withPermissions(permissions)));
        return buffer.toByteArray();
    }

    private static String allText(PortableDocument document) {
        return document.sections().stream().flatMap(section -> section.blocks().stream()).filter(Paragraph.class::isInstance)
                .flatMap(block -> ((Paragraph) block).inlines().stream()).filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining());
    }

    private static String read(byte[] pdf, String password) throws IOException {
        PdfReadOptions options = password == null ? PdfReadOptions.DEFAULT : PdfReadOptions.DEFAULT.withPassword(password);
        return allText(new PdfDocumentReader().read(new ByteArrayInputStream(pdf), options).document());
    }

    private static String readLegacy(byte[] pdf, String password) throws IOException {
        return String.join("", new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf), PdfReadOptions.DEFAULT.withPassword(password)));
    }

    @Test
    void writesEncryptDictionary() throws IOException {
        String latin = new String(write("Body", "user", "owner", PdfPermissions.ALL), StandardCharsets.ISO_8859_1);
        for (String expected : List.of("/Encrypt ", "/Filter /Standard", "/V 5 ", "/R 6 ", "/CFM /AESV3", "/OE <", "/UE <", "/Perms <", "/ExtensionLevel 8 ", "/StmF /StdCF",
                "/StrF /StdCF", "/ID [<")) {
            assertTrue(latin.contains(expected), expected);
        }
        String secret = new String(write("SecretBodyText", "user", "owner", PdfPermissions.ALL), StandardCharsets.ISO_8859_1);
        assertTrue(!secret.contains("SecretBodyText") && !secret.contains("SecretTitle") && !secret.contains("xpacket"), "strings, streams and metadata are encrypted");
    }

    @Test
    void roundTripsWithPasswords() throws IOException {
        byte[] bytes = write("Body text", "user", "owner", PdfPermissions.ALL);
        assertTrue(read(bytes, "user").contains("Body text") && read(bytes, "owner").contains("Body text"));
        assertThrows(DocumentValidationException.class, () -> read(bytes, "wrong"));
        assertThrows(DocumentValidationException.class, () -> read(bytes, null));
        byte[] open = write("EncryptedBody", "", "owner", PdfPermissions.ALL);
        assertTrue(read(open, null).contains("EncryptedBody"), "an empty user password opens the file");
        List<String> pages = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(open));
        assertTrue(pages.size() == 1 && pages.get(0).contains("EncryptedBody"));
    }

    @Test
    void readsAes256() throws IOException {
        byte[] pdf;
        try (java.io.InputStream input = PdfEncryptionTest.class.getResourceAsStream("/encryption/aes256-r6.pdf")) {
            pdf = input.readAllBytes();
        }
        assertTrue(read(pdf, "user").contains("Aes256BodyText") && read(pdf, "owner").contains("Aes256BodyText"));
        assertThrows(DocumentValidationException.class, () -> read(pdf, "wrong"));
        String latin = new String(pdf, StandardCharsets.ISO_8859_1);
        int at = latin.indexOf("/UE <") + 5 + 64;
        String padded = (latin.substring(0, at) + "0".repeat(32) + latin.substring(at)).replace("startxref\n2304", "startxref\n2336");
        assertTrue(read(padded.getBytes(StandardCharsets.ISO_8859_1), "user").contains("Aes256BodyText"), "/UE longer than 32 bytes is read");
    }

    @Test
    void appliesPermissions() throws IOException {
        PdfFile file = PdfFile.load(write("Body", "user", "owner", PdfPermissions.PRINT), "user");
        long permissions = file.integer(file.dictionary(file.trailer().get("Encrypt")).get("P"));
        int bits = (int) permissions;
        assertEquals(PdfStandardSecurity.toPermissionBits(PdfPermissions.PRINT), bits);
        assertTrue((bits & (1 << 2)) != 0 && (bits & (1 << 4)) == 0 && (bits & 0xC0) == 0xC0 && (bits & 0xFFFFF000) == 0xFFFFF000);
    }

    @Test
    void computesKeysAndPasswords() {
        byte[] fileKey = new byte[16];
        for (int index = 0; index < 16; index++) {
            fileKey[index] = (byte) index;
        }
        // Known answers: MD5(fileKey || obj(3 LE) || gen(2 LE) [|| "sAlT"]).
        assertEquals("063ab06f16f31162b6d841f9f65dc7ca", HexFormat.of().formatHex(PdfStandardSecurity.computeObjectKey(fileKey, 42, 0, false)));
        assertEquals("2919ac0df76d4bb433a76f28b3c63f40", HexFormat.of().formatHex(PdfStandardSecurity.computeObjectKey(fileKey, 42, 0, true)));
        for (String user : List.of("", "user")) {
            PdfStandardSecurity security = PdfStandardSecurity.create(user, null, PdfPermissions.PRINT);
            byte[] hash = PdfStandardSecurity.hashR6(PdfStandardSecurity.passwordBytes(user), Arrays.copyOfRange(security.o, 32, 40), Arrays.copyOf(security.u, 48));
            assertFalse(Arrays.equals(hash, Arrays.copyOf(security.o, 32)), "without an owner password the user password has no owner rights");
        }
        java.util.function.Function<String, String> mapped = password -> new String(PdfStandardSecurity.passwordBytes(password), StandardCharsets.UTF_8);
        assertTrue(mapped.apply("a­b").equals("ab") && mapped.apply("a‍b").equals("ab"), "SASLprep: mapped to nothing");
        assertTrue(mapped.apply("a b").equals("a b") && mapped.apply("a　b").equals("a b"), "SASLprep: non-ASCII spaces");
        assertEquals("fix", mapped.apply("ﬁx"));
        assertEquals(127, PdfStandardSecurity.passwordBytes("ä".repeat(100)).length);
        assertThrows(DocumentValidationException.class, () -> PdfStandardSecurity.create("a\uD800b", null, PdfPermissions.ALL), "a lone surrogate is reported");
    }

    @Test
    void rejectsEncryptionWithPdfA() {
        assertThrows(IllegalArgumentException.class, () -> new PdfDocumentWriter().write(PortableDocument.create().paragraph("Body").build(), new ByteArrayOutputStream(),
                PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B).withEncryption(new PdfEncryptionOptions().withUserPassword("user"))));
    }

    private static byte[] legacyPdf(String password, String filters, boolean encrypted, boolean unpadded) throws GeneralSecurityException {
        byte[] id = new byte[16];
        for (int index = 0; index < 16; index++) {
            id[index] = (byte) (index + 1);
        }
        byte[] owner = PdfStandardSecurity.computeOwnerEntry("owner", password, 4, 16);
        byte[] key = PdfStandardSecurity.computeEncryptionKey(PdfStandardSecurity.padPassword(password), owner, -1028, id, 4, 16, true);
        byte[] user = PdfStandardSecurity.computeUserEntry(key, id, 4);
        // 80 bytes: without padding the data still fills whole AES blocks.
        byte[] content = ("BT /F1 12 Tf 72 700 Td (HELLOWORLD) Tj ET" + " ".repeat(39)).getBytes(StandardCharsets.US_ASCII);
        if (encrypted) {
            Cipher aes = Cipher.getInstance(unpadded ? "AES/CBC/NoPadding" : "AES/CBC/PKCS5Padding");
            aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(PdfStandardSecurity.computeObjectKey(key, 5, 0, true), "AES"), new IvParameterSpec(new byte[16]));
            byte[] cipher = aes.doFinal(content);
            content = new byte[16 + cipher.length];
            System.arraycopy(cipher, 0, content, 16, cipher.length);
        }
        HexFormat hex = HexFormat.of().withUpperCase();
        String[] objects = {"<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
            "<< /Length " + content.length + " >>\nstream\n" + new String(content, StandardCharsets.ISO_8859_1) + "\nendstream",
            "<< /Filter /Standard /V 4 /R 4 /Length 128 /P -1028 /O <" + hex.formatHex(owner) + "> /U <" + hex.formatHex(user) + "> " + filters + " >>"};
        StringBuilder builder = new StringBuilder("%PDF-1.7\n");
        int[] offsets = new int[objects.length];
        for (int index = 0; index < objects.length; index++) {
            offsets[index] = builder.length();
            builder.append(index + 1).append(" 0 obj\n").append(objects[index]).append("\nendobj\n");
        }
        int xref = builder.length();
        builder.append("xref\n0 7\n0000000000 65535 f \n");
        for (int offset : offsets) {
            builder.append(String.format("%010d", offset)).append(" 00000 n \n");
        }
        builder.append("trailer << /Size 7 /Root 1 0 R /Encrypt 6 0 R /ID [<").append(hex.formatHex(id)).append("><").append(hex.formatHex(id)).append(">] >>\nstartxref\n")
                .append(xref).append("\n%%EOF\n");
        return builder.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void readsLegacyCryptFilters() throws Exception {
        assertTrue(readLegacy(legacyPdf("userpw", "/StmF /Identity /StrF /Identity", false, false), "userpw").contains("HELLOWORLD"), "Identity: not decrypted");
        assertTrue(readLegacy(legacyPdf("userpw", "/CF << /StdCF << /CFM /AESV2 /Length 5 >> >> /StmF /StdCF /StrF /StdCF", true, false), "userpw").contains("HELLOWORLD"),
                "AESV2 ignores a wrong /Length");
        assertTrue(readLegacy(legacyPdf("userpw", "/CF << /StdCF << /CFM /AESV2 /Length 16 >> >> /StmF /StdCF /StrF /StdCF", true, true), "userpw").contains("HELLOWORLD"),
                "data without a valid padding is kept");
        String filters = "/StmF /Identity /StrF /Identity";
        assertTrue(readLegacy(legacyPdf("€uro", filters, false, false), "€uro").contains("HELLOWORLD"), "the euro sign is PDFDocEncoded");
        assertTrue(PdfStandardSecurity.padPassword("€")[0] == (byte) 0xA0 && PdfStandardSecurity.padPassword("Ž")[0] == (byte) 0x99);
        byte[] question = legacyPdf("?uro", filters, false, false);
        assertThrows(DocumentValidationException.class, () -> readLegacy(question, "€uro"));
        assertThrows(DocumentValidationException.class, () -> readLegacy(question, "Жuro"));
    }
}
