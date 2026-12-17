package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.FormField;
import com.maganati.reglet.FormFieldKind;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.RegletError;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.pdf.internal.PdfCrypto;
import com.maganati.reglet.pdf.internal.PdfStandardSecurity;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.crypto.Cipher;
import org.junit.jupiter.api.Test;

/** The PDF form cases of the C# PdfFormChecks (ADR-0024 tagging and band fields, ADR-0052 existing AcroForms). */
class PdfFormTest {
    private record Edited(byte[] bytes, WriteResult result) {}

    private static Paragraph text(String text) {
        return new Paragraph(new TextRun(text));
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)));
    }

    private static byte[] pdf(PortableDocument document) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            new PdfDocumentWriter().write(document, output);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return output.toByteArray();
    }

    private static String latin(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static String appended(byte[] all, byte[] original) {
        return latin(Arrays.copyOfRange(all, original.length, all.length));
    }

    private static Map<String, String> values(String... pairs) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            values.put(pairs[index], pairs[index + 1]);
        }
        return values;
    }

    private static Edited fill(byte[] pdf, Map<String, String> values) throws IOException {
        return fill(pdf, values, null);
    }

    private static Edited fill(byte[] pdf, Map<String, String> values, PdfFormFillOptions options) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = PdfForm.fill(new ByteArrayInputStream(pdf), output, values, options);
        return new Edited(output.toByteArray(), result);
    }

    private static Edited flatten(byte[] pdf, List<String> names) throws IOException {
        return flatten(pdf, names, null);
    }

    private static Edited flatten(byte[] pdf, List<String> names, PdfFormFillOptions options) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = PdfForm.flatten(new ByteArrayInputStream(pdf), output, names, options);
        return new Edited(output.toByteArray(), result);
    }

    private static List<PdfFormField> read(byte[] pdf) throws IOException {
        return PdfForm.read(new ByteArrayInputStream(pdf)).fields();
    }

    private static Map<String, PdfFormField> byName(byte[] pdf) throws IOException {
        Map<String, PdfFormField> fields = new LinkedHashMap<>();
        read(pdf).forEach(field -> fields.put(field.name(), field));
        return fields;
    }

    private static List<String> pages(byte[] pdf) throws IOException {
        return new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf));
    }

    private static String messages(WriteResult result) {
        return result.warnings().stream().map(WriteWarning::message).collect(Collectors.joining(" | "));
    }

    private static long count(WriteResult result, String needle) {
        return result.warnings().stream().filter(warning -> warning.message().contains(needle)).count();
    }

    private static FontFace greek(int[]... characters) {
        return FontFace.load(SyntheticFont.glyphFont("GreekSans", null, characters));
    }

    /** A PDF of the given objects (numbered from 1, the first the catalog) with a classic cross-reference table. */
    private static byte[] handmade(String... objects) {
        StringBuilder pdf = new StringBuilder("%PDF-1.7\n");
        List<Integer> offsets = new ArrayList<>();
        for (int index = 0; index < objects.length; index++) {
            offsets.add(pdf.length());
            pdf.append(index + 1).append(" 0 obj\n").append(objects[index]).append("\nendobj\n");
        }
        int xref = pdf.length();
        pdf.append("xref\n0 ").append(objects.length + 1).append("\n0000000000 65535 f \n");
        for (int offset : offsets) {
            pdf.append(String.format("%010d", offset)).append(" 00000 n \n");
        }
        pdf.append("trailer\n<< /Size ").append(objects.length + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        return pdf.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void readsFillsAndFlattensOwnForm() throws IOException {
        // ADR-0052 on a form Reglet writes: every kind is read, filled as an update and flattened into the page.
        byte[] original = pdf(document(text("Form"),
                new FormField(FormFieldKind.TEXT, "name").withValue("x").withMaxLength(30),
                new FormField(FormFieldKind.CHECK_BOX, "news"),
                new FormField(FormFieldKind.RADIO_BUTTON, "size").withExportValue("s"),
                new FormField(FormFieldKind.RADIO_BUTTON, "size").withExportValue("l").withChecked(true),
                new FormField(FormFieldKind.DROP_DOWN, "country", null, null, List.of("DE", "CH")).withValue("DE"),
                new FormField(FormFieldKind.TEXT, "note", null, Length.fromPoints(60), null).withMultiline(true).withReadOnly(true)));
        Map<String, PdfFormField> fields = byName(original);
        assertEquals(5, fields.size());
        PdfFormField name = fields.get("name");
        assertTrue(name.kind() == PdfFormFieldKind.TEXT && "x".equals(name.value()) && Integer.valueOf(30).equals(name.maxLength())
                && Integer.valueOf(1).equals(name.page()), name.toString());
        assertTrue(fields.get("news").kind() == PdfFormFieldKind.CHECK_BOX && (fields.get("news").value() == null || "Off".equals(fields.get("news").value())));
        assertTrue(fields.get("size").kind() == PdfFormFieldKind.RADIO_BUTTON && "l".equals(fields.get("size").value()));
        assertEquals(List.of("s", "l"), fields.get("size").options().stream().map(PdfFormOption::exportValue).toList());
        assertTrue(fields.get("country").kind() == PdfFormFieldKind.COMBO_BOX && "DE".equals(fields.get("country").value()));
        assertEquals(List.of("DE", "CH"), fields.get("country").options().stream().map(PdfFormOption::text).toList());
        assertTrue(fields.get("note").multiline() && fields.get("note").readOnly());

        Edited filled = fill(original, values("name", "Ada Lovelace", "news", "true", "size", "s", "country", "CH", "note", "First line\nSecond line",
                "missing", "x", "size2", "x"));
        assertArrayEquals(original, Arrays.copyOf(filled.bytes(), original.length), "an update: the original bytes stay as they are");
        assertEquals(2, count(filled.result(), "no field is named"), "unknown names are reported");
        Map<String, PdfFormField> again = byName(filled.bytes());
        assertEquals("Ada Lovelace", again.get("name").value());
        assertEquals(again.get("news").options().get(0).exportValue(), again.get("news").value());
        assertEquals("s", again.get("size").value());
        assertEquals("CH", again.get("country").value());
        assertEquals("First line\nSecond line", again.get("note").value());
        Edited wrong = fill(original, values("country", "FR", "size", "m", "news", "maybe", "name", "a".repeat(31), "note", "Ω"));
        assertEquals(5, wrong.result().warnings().size(), "a value that is no option, no button, no state, too long or not in WinAnsi: " + messages(wrong.result()));

        // Flattened: the values are page content, the form is gone.
        Edited flat = flatten(filled.bytes(), null);
        assertTrue(flat.result().warnings().isEmpty(), messages(flat.result()));
        assertTrue(read(flat.bytes()).isEmpty(), "no field is left");
        String page = pages(flat.bytes()).get(0);
        assertTrue(page.contains("Ada Lovelace") && page.contains("CH") && page.contains("Second line"), page);

        // Only some fields: the others stay fillable.
        Edited partly = flatten(filled.bytes(), List.of("name"));
        assertEquals(List.of("country", "news", "note", "size"), read(partly.bytes()).stream().map(PdfFormField::name).sorted().toList());
        // Review: a page flattened in two steps keeps both values (the second step took the first one's form name).
        String twice = pages(flatten(partly.bytes(), List.of("country")).bytes()).get(0);
        assertTrue(twice.contains("Ada Lovelace") && twice.contains("CH"), twice);
    }

    @Test
    void readsForeignFieldTree() throws IOException {
        // A form as other programs write it: a parent with kids (names joined by periods), entries inherited from the
        // parent, a radio group with /Opt, the AcroForm in the catalog itself with an XFA entry and a calculation order.
        byte[] bytes = handmade(
                "<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [4 0 R 7 0 R] /DA (/Helv 0 Tf 0 0 1 rg) /XFA 9 0 R /CO [5 0 R] >> >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 300] /Annots [5 0 R 6 0 R 8 0 R 10 0 R] /Resources << >> >>",
                "<< /T (person) /FT /Tx /Kids [5 0 R 6 0 R] >>",
                "<< /T (name) /Type /Annot /Subtype /Widget /Rect [10 250 150 270] /P 3 0 R /Parent 4 0 R /Q 1 >>",
                "<< /T (city) /Type /Annot /Subtype /Widget /Rect [10 220 150 240] /P 3 0 R /Parent 4 0 R /V (Bern) >>",
                "<< /T (choice) /FT /Btn /Ff 49152 /Opt [(yes) (no)] /V /1 /Kids [8 0 R 10 0 R] >>",
                "<< /Type /Annot /Subtype /Widget /Rect [10 180 22 192] /Parent 7 0 R /AS /Off /AP << /N << /0 11 0 R /Off 11 0 R >> >> >>",
                "<< /Length 0 >>\nstream\n\nendstream",
                "<< /Type /Annot /Subtype /Widget /Rect [30 180 42 192] /Parent 7 0 R /AS /1 /AP << /N << /1 11 0 R /Off 11 0 R >> >> >>",
                "<< /Type /XObject /Subtype /Form /BBox [0 0 12 12] /Length 0 >>\nstream\n\nendstream");
        PdfFormReadResult read = PdfForm.read(new ByteArrayInputStream(bytes));
        assertEquals(List.of("person.name:TEXT:null", "person.city:TEXT:Bern", "choice:RADIO_BUTTON:1"),
                read.fields().stream().map(field -> field.name() + ":" + field.kind() + ":" + field.value()).toList());
        assertTrue(read.warnings().stream().anyMatch(warning -> warning.message().contains("XFA"))
                && read.warnings().stream().anyMatch(warning -> warning.message().contains("JavaScript")), "XFA and calculations are reported");

        Edited filled = fill(bytes, values("person.name", "Grace", "choice", "yes"));
        PdfFormReadResult after = PdfForm.read(new ByteArrayInputStream(filled.bytes()));
        assertEquals(List.of("person.name:Grace", "person.city:Bern", "choice:0"), after.fields().stream().map(field -> field.name() + ":" + field.value()).toList(),
                "filled through the inline AcroForm, the radio button by its /Opt value");
        assertFalse(after.warnings().stream().anyMatch(warning -> warning.message().contains("XFA")));
        assertEquals(1, count(filled.result(), "XFA form is removed"));
        String appearance = appended(filled.bytes(), bytes);
        assertTrue(appearance.contains("0 0 1 rg") && appearance.contains("(Grace) Tj"), "the appearance takes the colour of the inherited /DA: " + appearance);

        Edited flat = flatten(filled.bytes(), null);
        assertTrue(read(flat.bytes()).isEmpty() && pages(flat.bytes()).get(0).contains("Grace"), "flattened, the form is gone");

        // Review: one kid flattened leaves its sibling in the parent; both flattened, the parent goes too.
        Edited one = flatten(filled.bytes(), List.of("person.name"));
        assertEquals(List.of("person.city", "choice"), read(one.bytes()).stream().map(PdfFormField::name).toList(), "a flattened kid leaves the tree");
        Edited both = flatten(one.bytes(), List.of("person.city"));
        assertEquals(List.of("choice"), read(both.bytes()).stream().map(PdfFormField::name).toList(), "a parent without kids leaves the tree");
    }

    @Test
    void fillsWithEmbeddedFont() throws IOException {
        // ADR-0052: a value Helvetica cannot show is drawn in an embedded font of the options (a subset with ToUnicode).
        byte[] original = pdf(document(new FormField(FormFieldKind.TEXT, "name"), new FormField(FormFieldKind.TEXT, "city")));
        FontFace face = greek(new int[] {'Ω', 1}, new int[] {'μ', 2}, new int[] {'ε', 3}, new int[] {' ', 4});
        PdfFormFillOptions options = new PdfFormFillOptions().withFonts(FontCollection.EMPTY.add(face));
        Edited filled = fill(original, values("name", "Ωμε με", "city", "Bern"), options);
        assertTrue(filled.result().warnings().isEmpty(), messages(filled.result()));
        String appended = appended(filled.bytes(), original);
        assertTrue(appended.contains("/Type0") && appended.contains("/FontFile2") && appended.contains("(Bern) Tj"),
                "the Greek value embeds the font, the Latin one stays Helvetica");
        assertEquals("Ωμε με", byName(filled.bytes()).get("name").value());
        String text = pages(flatten(filled.bytes(), null).bytes()).get(0);
        assertTrue(text.contains("Ωμε με") && text.contains("Bern"), "the page text through ToUnicode: " + text);

        // One family for every value: a value it cannot show is reported; without fonts the Greek value is not filled.
        Edited only = fill(original, values("name", "Ωμ", "city", "Bern"), options.withFontFamily("GreekSans"));
        assertTrue(only.result().warnings().size() == 1 && only.result().warnings().get(0).message().contains("\"city\""),
                "Bern has no glyphs in the family: " + messages(only.result()));
        assertEquals(1, fill(original, values("name", "Ωμ")).result().warnings().size(), "without fonts it is reported");
    }

    @Test
    void fillsCombsRichTextAndLists() throws IOException {
        // ADR-0052: a comb field draws a character per cell, a rich text field drops its stale rich value, a list box
        // with multiple selection takes several entries (an array value, /I) and shows all entries with the chosen ones.
        byte[] form = handmade(
                "<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [4 0 R 5 0 R 6 0 R] /DA (/Helv 10 Tf 0 g) >> >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 300] /Annots [4 0 R 5 0 R 6 0 R] >>",
                "<< /T (zip) /FT /Tx /Ff 16777216 /MaxLen 5 /Subtype /Widget /Rect [10 250 110 270] >>",
                "<< /T (rich) /FT /Tx /Ff 33554432 /V (old) /RV (<body>old</body>) /Subtype /Widget /Rect [10 220 150 240] >>",
                "<< /T (colors) /FT /Ch /Ff 2097152 /Opt [(Red) (Green) (Blue)] /Subtype /Widget /Rect [10 150 150 210] >>");
        Edited filled = fill(form, values("zip", "12345", "rich", "new", "colors", "Red\nBlue"));
        String appended = appended(filled.bytes(), form);
        Map<String, PdfFormField> read = byName(filled.bytes());
        assertTrue(filled.result().warnings().isEmpty(), messages(filled.result()));
        assertEquals("12345", read.get("zip").value());
        assertEquals("new", read.get("rich").value());
        assertEquals("Red, Blue", read.get("colors").value());
        assertTrue(appended.contains("(1) Tj") && appended.contains("(5) Tj"), "a comb draws each character");
        assertTrue(!appended.contains("/RV") && appended.contains("/I [0 2 ]") && appended.contains("(Green) Tj") && appended.contains("0.6 0.75 0.85 rg"),
                "no rich value; the list with its indexes and highlight: " + appended);
        Edited single = fill(handmade(
                "<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [4 0 R] >> >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 300] /Annots [4 0 R] >>",
                "<< /T (one) /FT /Ch /Opt [(A) (B)] /Subtype /Widget /Rect [10 150 150 210] >>"), values("one", "A\nB"));
        assertTrue(single.result().warnings().size() == 1 && single.result().warnings().get(0).message().contains("takes one entry"),
                "a list without multiple selection takes one entry");

        // Flatten draws a value the form leaves to the viewer in a font of the options.
        byte[] viewer = handmade(
                "<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [4 0 R] /NeedAppearances true >> >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 300] /Annots [4 0 R] >>",
                "<< /T (name) /FT /Tx /V <FEFF03A903BC> /Subtype /Widget /Rect [10 250 150 270] >>");
        Edited flat = flatten(viewer, null, new PdfFormFillOptions().withFonts(FontCollection.EMPTY.add(greek(new int[] {'Ω', 1}, new int[] {'μ', 2}))));
        assertTrue(flat.result().warnings().isEmpty() && pages(flat.bytes()).get(0).contains("Ωμ"), "flattened in the font of the options: " + messages(flat.result()));
    }

    @Test
    void fillsEncryptedForm() throws IOException {
        // ADR-0052: an encrypted form is filled and flattened with its password; the update is encrypted with its key.
        PortableDocument document = document(new FormField(FormFieldKind.TEXT, "name"), new FormField(FormFieldKind.CHECK_BOX, "ok"));
        ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, encrypted,
                PdfWriteOptions.DEFAULT.withEncryption(new PdfEncryptionOptions().withUserPassword("user").withOwnerPassword("owner")));
        byte[] source = encrypted.toByteArray();
        PdfFormFillOptions user = new PdfFormFillOptions().withPassword("user");
        Edited filled = fill(source, values("name", "Secret Agent", "ok", "true"), user);
        assertTrue(filled.result().warnings().isEmpty(), messages(filled.result()));
        String appended = appended(filled.bytes(), source);
        assertTrue(!appended.contains("Secret Agent") && appended.contains("/Encrypt"), "the update is encrypted and names its handler");
        Map<String, String> read = new LinkedHashMap<>();
        PdfForm.read(new ByteArrayInputStream(filled.bytes()), new PdfReadOptions().withPassword("owner")).fields().forEach(field -> read.put(field.name(), field.value()));
        assertTrue("Secret Agent".equals(read.get("name")) && !"Off".equals(read.get("ok")), "read back with the owner password: " + read);
        byte[] flat = flatten(filled.bytes(), null, user).bytes();
        assertTrue(new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(flat), new PdfReadOptions().withPassword("user")).get(0).contains("Secret Agent"),
                "flattened in the encrypted file");
        assertThrows(DocumentValidationException.class, () -> fill(source, values("name", "x"), new PdfFormFillOptions().withPassword("wrong")),
                "a wrong password is an error before anything is written");

        // Review: the permissions of the user password hold; the owner password may do all.
        ByteArrayOutputStream locked = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, locked, PdfWriteOptions.DEFAULT.withEncryption(
                new PdfEncryptionOptions().withUserPassword("user").withOwnerPassword("owner").withPermissions(PdfPermissions.PRINT)));
        DocumentValidationException fillRefused = assertThrows(DocumentValidationException.class, () -> fill(locked.toByteArray(), values("name", "x"), user));
        DocumentValidationException flattenRefused = assertThrows(DocumentValidationException.class, () -> flatten(locked.toByteArray(), null, user));
        assertTrue(fillRefused.getMessage().contains("permissions") && flattenRefused.getMessage().contains("permissions"));
        assertTrue(fill(locked.toByteArray(), values("name", "x"), new PdfFormFillOptions().withPassword("owner")).result().warnings().isEmpty(), "the owner may fill");
    }

    @Test
    void fillsReviewCases() throws IOException {
        // The form's /DA is the default of a field without one; a password field shows stars; nothing to fill writes nothing.
        byte[] form = handmade(
                "<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [4 0 R 5 0 R] /DA (/Helv 20 Tf 1 0 0 rg) >> >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 300] /Annots [4 0 R 5 0 R] >>",
                "<< /T (plain) /FT /Tx /Subtype /Widget /Rect [10 250 150 280] >>",
                "<< /T (pw) /FT /Tx /Ff 8192 /Subtype /Widget /Rect [10 200 150 230] >>");
        Edited filled = fill(form, values("plain", "Big", "pw", "s3cret"));
        String appended = appended(filled.bytes(), form);
        String plainStream = appended.substring(0, appended.indexOf("(Big) Tj"));
        plainStream = plainStream.substring(plainStream.lastIndexOf("stream"));
        assertTrue(plainStream.contains("/Helv 20 Tf") && plainStream.contains("1 0 0 rg"), "the form's /DA: " + plainStream);
        assertTrue(appended.contains("(******) Tj") && !appended.contains("(s3cret) Tj"), "a password field draws stars, not the value");
        assertArrayEquals(form, fill(form, values("missing", "x")).bytes(), "nothing to fill: the file unchanged");

        // An object of another generation is reported (the update writes generation 0).
        List<String> lines = new ArrayList<>(List.of(latin(form).replace("4 0 obj", "4 1 obj").split("\n", -1)));
        int entry = lines.indexOf("xref") + 2 + 4;
        lines.set(entry, lines.get(entry).replace(" 00000 n", " 00001 n"));
        Edited generation = fill(String.join("\n", lines).getBytes(StandardCharsets.ISO_8859_1), values("plain", "x"));
        assertEquals(1, count(generation.result(), "generation 1"), "another generation is reported: " + messages(generation.result()));
    }

    @Test
    void fillsLegacyEncryptionForPoppler() throws Exception {
        // RC4 128 bit and AES-128 forms, filled and flattened with the user password, as poppler reads them: the update's
        // strings and streams use the form's own method. The poppler check is skipped without pdftotext.
        for (boolean aes : new boolean[] {false, true}) {
            byte[] form = legacyEncryptedForm(aes);
            PdfFormFillOptions options = new PdfFormFillOptions().withPassword("user");
            Edited filled = fill(form, values("enc", "Poppler reads me"), options);
            assertTrue(filled.result().warnings().isEmpty(), messages(filled.result()));
            byte[] flat = flatten(filled.bytes(), null, options).bytes();
            assertTrue(PdfForm.read(new ByteArrayInputStream(flat), new PdfReadOptions().withPassword("user")).fields().isEmpty(), "flattened");
            assertTrue(new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(flat), new PdfReadOptions().withPassword("user")).get(0)
                    .contains("Poppler reads me"), "the value on the page");
            String text = poppler(flat, "user");
            if (text != null) {
                assertTrue(text.contains("Poppler reads me"), (aes ? "AES-128" : "RC4") + " update read by poppler: " + text);
            }
        }
    }

    /** A one-field form encrypted with RC4 128 bit (V2 R3) or AES-128 (V4 R4), user password "user". */
    private static byte[] legacyEncryptedForm(boolean aes) {
        byte[] id = new byte[16];
        for (int index = 0; index < id.length; index++) {
            id[index] = (byte) (index + 1);
        }
        int revision = aes ? 4 : 3;
        byte[] owner = PdfStandardSecurity.computeOwnerEntry("owner", "user", revision, 16);
        byte[] key = PdfStandardSecurity.computeEncryptionKey(PdfStandardSecurity.padPassword("user"), owner, -4, id, revision, 16, true);
        byte[] user = PdfStandardSecurity.computeUserEntry(key, id, revision);
        byte[] objectKey = PdfStandardSecurity.computeObjectKey(key, 4, 0, aes);
        byte[] name = "enc".getBytes(StandardCharsets.US_ASCII);
        byte[] encryptedName = aes ? PdfCrypto.concat(new byte[16], PdfCrypto.aes(Cipher.ENCRYPT_MODE, "CBC", "PKCS5Padding", objectKey, new byte[16], name))
                : PdfStandardSecurity.rc4(objectKey, name);
        HexFormat hex = HexFormat.of().withUpperCase();
        String filters = aes ? "/V 4 /R 4 /CF << /StdCF << /CFM /AESV2 /Length 16 >> >> /StmF /StdCF /StrF /StdCF" : "/V 2 /R 3";
        byte[] plain = handmade(
                "<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [4 0 R] >> >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 400] /Annots [4 0 R] >>",
                "<< /T <" + hex.formatHex(encryptedName) + "> /FT /Tx /Subtype /Widget /Rect [20 300 380 330] /P 3 0 R >>",
                "<< /Filter /Standard " + filters + " /Length 128 /P -4 /O <" + hex.formatHex(owner) + "> /U <" + hex.formatHex(user) + "> >>");
        String ids = hex.formatHex(id);
        return latin(plain).replace("/Root 1 0 R", "/Root 1 0 R /Encrypt 5 0 R /ID [<" + ids + "><" + ids + ">]").getBytes(StandardCharsets.ISO_8859_1);
    }

    /** The text pdftotext reads, or null when poppler is not installed. */
    private static String poppler(byte[] pdf, String password) throws IOException, InterruptedException {
        Path path = Files.createTempFile("reglet-form-", ".pdf");
        try {
            Files.write(path, pdf);
            Process process;
            try {
                process = new ProcessBuilder("pdftotext", "-upw", password, path.toString(), "-").redirectErrorStream(true).start();
            } catch (IOException notInstalled) {
                return null;
            }
            String text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            process.waitFor(60, TimeUnit.SECONDS);
            return process.exitValue() == 0 ? text : "pdftotext failed: " + text;
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    void rejectsMalformedFormsCleanly() throws IOException {
        // Damaged copies of a filled form: reading, filling and flattening either work or fail with a Reglet error.
        byte[] form = pdf(document(text("x"), new FormField(FormFieldKind.TEXT, "name").withValue("Ada"), new FormField(FormFieldKind.CHECK_BOX, "ok")));
        Random random = new Random(7);
        String alphabet = "0123456789/<>[]() R";
        for (int round = 0; round < 150; round++) {
            byte[] damaged = form.clone();
            for (int flip = 0; flip < 8; flip++) {
                damaged[random.nextInt(damaged.length)] = (byte) alphabet.charAt(random.nextInt(alphabet.length()));
            }
            List<Action> actions = List.of(
                    () -> PdfForm.read(new ByteArrayInputStream(damaged)),
                    () -> PdfForm.fill(new ByteArrayInputStream(damaged), new ByteArrayOutputStream(), values("name", "x", "ok", "true")),
                    () -> PdfForm.flatten(new ByteArrayInputStream(damaged), new ByteArrayOutputStream()));
            for (Action action : actions) {
                try {
                    action.run();
                } catch (RuntimeException exception) {
                    if (!(exception instanceof RegletError)) {
                        throw new AssertionError("round " + round + ": not a Reglet error", exception);
                    }
                }
            }
        }
    }

    private interface Action {
        void run() throws IOException;
    }

    @Test
    void tagsFields() throws IOException {
        // PDF/UA: each widget has a Form element in the reading order, which references it (OBJR), and a /StructParent key
        // that the parent tree maps to that element; a skipped field leaves no element behind.
        String pdf = latin(pdf(document(text("Before"), new FormField(FormFieldKind.TEXT, "name").withToolTip("Your name"),
                new FormField(FormFieldKind.TEXT, "name"), text("After"))));
        Matcher forms = Pattern.compile("/S /Form /P (\\d+) 0 R /Pg \\d+ 0 R /Alt \\(Your name\\) /K <</Type /OBJR /Obj (\\d+) 0 R").matcher(pdf);
        assertTrue(forms.find(), "a Form element for the written widget");
        String widget = forms.group(2);
        assertFalse(forms.find(), "one Form element");
        Matcher keyMatch = Pattern.compile(widget + " 0 obj\n<</Type /Annot /Subtype /Widget [^>]*?/StructParent (\\d+)").matcher(pdf);
        Matcher elementMatch = Pattern.compile("(\\d+) 0 obj\n<</Type /StructElem /S /Form").matcher(pdf);
        assertTrue(keyMatch.find() && elementMatch.find());
        String nums = pdf.substring(pdf.indexOf("/Nums ["));
        nums = nums.substring(0, nums.indexOf(">>"));
        assertTrue(nums.contains("]" + keyMatch.group(1) + " " + elementMatch.group(1) + " 0 R"),
                "the parent tree maps the widget's key " + keyMatch.group(1) + " to its element " + elementMatch.group(1) + ": " + nums);
        assertEquals(2, pdf.split("/S /Form", -1).length, "the skipped second field left no element");

        // Review: a field in a table cell is a kid of the cell's paragraph, next to its content, so the tree reaches it.
        String cell = latin(pdf(document(new TableBlock(List.of(new TableRow(new TableCell(List.of(new FormField(FormFieldKind.TEXT, "inCell")))))))));
        Matcher form = Pattern.compile("(\\d+) 0 obj\n<</Type /StructElem /S /Form /P (\\d+) 0 R").matcher(cell);
        assertTrue(form.find());
        Matcher parent = Pattern.compile(form.group(2) + " 0 obj\n<</Type /StructElem [^\n]*").matcher(cell);
        assertTrue(parent.find() && parent.group().contains(form.group(1) + " 0 R"), "the Form element is reachable: " + cell);
    }

    @Test
    void writesFieldsInBands() throws IOException {
        // A field of a header is drawn on every page: one field with a widget per page, filled and flattened on all.
        List<Block> body = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            body.add(text("Page " + (page + 1)));
            body.add(new PageBreak());
        }
        body.remove(body.size() - 1);
        Section section = new Section(body).withHeader(new HeaderFooter(new FormField(FormFieldKind.TEXT, "reference").withValue("R-1")));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult written = new PdfDocumentWriter().write(new PortableDocument(new DocumentMetadata(), section), output);
        byte[] pdf = output.toByteArray();
        List<PdfFormField> fields = read(pdf);
        assertTrue(written.warnings().isEmpty(), messages(written));
        assertEquals(1, fields.size(), "one field for the header");
        assertTrue(fields.get(0).name().equals("reference") && "R-1".equals(fields.get(0).value()) && Integer.valueOf(1).equals(fields.get(0).page()));
        Pattern kids = Pattern.compile("/Kids \\[\\d+ 0 R \\d+ 0 R \\d+ 0 R \\]");
        assertTrue(kids.matcher(latin(pdf)).find(), "a widget on each page");
        assertEquals(4, latin(pdf).split("/S /Form", -1).length, "each widget of the header is tagged");
        byte[] flat = flatten(fill(pdf, values("reference", "R-2")).bytes(), null).bytes();
        List<String> pages = pages(flat);
        assertTrue(pages.size() == 3 && pages.stream().allMatch(page -> page.contains("R-2")), "the value on every page: " + pages);

        // The same name in the first page's own header is the same field, not a duplicate.
        Section first = section.withFirstHeader(new HeaderFooter(new FormField(FormFieldKind.TEXT, "reference").withValue("R-1")));
        ByteArrayOutputStream both = new ByteArrayOutputStream();
        WriteResult bothWritten = new PdfDocumentWriter().write(new PortableDocument(new DocumentMetadata(), first), both);
        assertTrue(bothWritten.warnings().isEmpty(), messages(bothWritten));
        assertEquals(1, read(both.toByteArray()).size());
        assertTrue(kids.matcher(latin(both.toByteArray())).find(), "first and other headers share the field");
    }

    @Test
    void flatteningKeepsSignature() throws IOException {
        // Review (WorksWithSignature): flattening every field keeps the signature (it is no field to draw); named, it is
        // reported and kept. A form field updated after signing: the signature stays valid over its revision.
        TestCertificates.Signer signer = TestCertificates.create("Form signer");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document(text("x"), new FormField(FormFieldKind.TEXT, "name")), buffer,
                PdfWriteOptions.DEFAULT.withSignature(new PdfSignatureOptions(signer.certificate(), signer.key())));
        byte[] bytes = buffer.toByteArray();
        Edited flat = flatten(bytes, null);
        assertTrue(PdfSignatureReader.read(flat.bytes()).size() == 1 && flat.result().warnings().size() == 1
                && count(flat.result(), "report the signature as broken") == 1, "flattening keeps the signature and says that it breaks: " + messages(flat.result()));
        String signature = read(bytes).stream().filter(field -> field.kind() == PdfFormFieldKind.SIGNATURE).findFirst().orElseThrow().name();
        assertEquals(1, count(flatten(bytes, List.of(signature)).result(), "is a signature"), "a named signature is reported");

        byte[] filled = fill(bytes, values("name", "Ada")).bytes();
        List<PdfSignatureInfo> signatures = PdfSignatureReader.read(filled);
        assertTrue(signatures.size() == 1 && signatures.get(0).isValid(), signatures.toString());
        assertEquals("Ada", byName(filled).get("name").value(), "filled after signing");
        assertNull(byName(bytes).get("name").value());
    }

    /** FillsAuditCases: what the audit of the whole .NET repository found in the form editor. */
    @Test
    void fillsAuditCases() throws IOException {
        String page = "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Annots [5 0 R] >>";
        String pages = "<< /Type /Pages /Kids [3 0 R] /Count 1 >>";

        // A trailer whose /Size is below the objects of the table: the new objects get numbers above all of them.
        byte[] small = latin(handmade("<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [5 0 R] >> >>", pages, page, "<< >>",
                "<< /Type /Annot /Subtype /Widget /FT /Tx /T (name) /Rect [100 700 300 720] >>")).replace("/Size 6", "/Size 3").getBytes(StandardCharsets.ISO_8859_1);
        Edited smallFilled = fill(small, values("name", "Hello"));
        String smallTail = "\n" + appended(smallFilled.bytes(), small);
        assertTrue(smallFilled.result().warnings().isEmpty() && smallTail.contains("\n6 0 obj\n") && !smallTail.contains("\n3 0 obj\n") && !smallTail.contains("\n4 0 obj\n"),
                "a small /Size does not make the update replace objects");
        assertEquals("Hello", byName(smallFilled.bytes()).get("name").value());

        // A check box whose on states are named like the words for true: the named state is set, not the first one.
        byte[] boxes = handmade("<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [4 0 R] >> >>", pages,
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Annots [5 0 R 6 0 R] >>",
                "<< /FT /Btn /T (choice) /V /Off /Kids [5 0 R 6 0 R] >>",
                "<< /Type /Annot /Subtype /Widget /Parent 4 0 R /Rect [10 180 22 192] /AS /Off /AP << /N << /0 7 0 R /Off 7 0 R >> >> >>",
                "<< /Type /Annot /Subtype /Widget /Parent 4 0 R /Rect [30 180 42 192] /AS /Off /AP << /N << /1 7 0 R /Off 7 0 R >> >> >>",
                "<< /Type /XObject /Subtype /Form /BBox [0 0 12 12] /Length 0 >>\nstream\n\nendstream");
        assertTrue(appended(fill(boxes, values("choice", "1")).bytes(), boxes).contains("/V /1"), "the state \"1\" of a check box is that state");
        assertTrue(appended(fill(boxes, values("choice", "true")).bytes(), boxes).contains("/V /0"), "true is the first state of a check box");

        // Two fields of one name: both get the value.
        byte[] twins = handmade("<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [5 0 R 4 0 R] >> >>", pages,
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Annots [5 0 R 4 0 R] >>",
                "<< /Type /Annot /Subtype /Widget /FT /Tx /T (name) /Rect [100 600 300 620] >>",
                "<< /Type /Annot /Subtype /Widget /FT /Tx /T (name) /Rect [100 700 300 720] >>");
        assertEquals(List.of("Hello", "Hello"), read(fill(twins, values("name", "Hello")).bytes()).stream().map(PdfFormField::value).toList());

        // One widget listed many times, among the kids and the annotations: one appearance, not one for each mention.
        String repeated = "5 0 R ".repeat(300);
        StringBuilder options = new StringBuilder();
        for (int index = 0; index < 300; index++) {
            options.append("(o").append(index).append(") ");
        }
        byte[] list = handmade("<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [4 0 R] >> >>", pages,
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Annots [" + repeated + "] >>",
                "<< /FT /Ch /T (list) /Opt [" + options + "] /V (o1) /Kids [" + repeated + "] >>",
                "<< /Type /Annot /Subtype /Widget /Parent 4 0 R /Rect [100 600 300 700] >>");
        int filledLength = fill(list, values("list", "o2")).bytes().length;
        int flatLength = flatten(list, null).bytes().length;
        assertTrue(filledLength < 10 * list.length && flatLength < 10 * list.length, list.length + " -> " + filledLength + " and " + flatLength);

        // A long value in a very wide multiline field: wrapped in linear time.
        byte[] wide = handmade("<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [5 0 R] >> >>", pages, page, "<< >>",
                "<< /Type /Annot /Subtype /Widget /FT /Tx /Ff 4096 /T (note) /Rect [0 0 1000000000 50] /V (" + "a ".repeat(80_000) + ") >>");
        org.junit.jupiter.api.Assertions.assertTimeout(java.time.Duration.ofSeconds(4), () -> flatten(wide, null));
        String wrapped = latin(fill(handmade("<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [5 0 R] >> >>", pages, page, "<< >>",
                "<< /Type /Annot /Subtype /Widget /FT /Tx /Ff 4096 /T (note) /DA (/Helv 10 Tf 0 g) /Rect [0 0 60 100] >>"),
                values("note", "aaaa bbbb cccc  dddd\neeee")).bytes());
        assertTrue(wrapped.contains("(aaaa bbbb) Tj") && wrapped.contains("(cccc  dddd) Tj") && wrapped.contains("(eeee) Tj"), "a multiline value breaks at the spaces that fit");

        // A null value is the caller's mistake, not a damaged file.
        Map<String, String> nothing = new java.util.HashMap<>();
        nothing.put("name", null);
        assertEquals(IllegalArgumentException.class, org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> fill(twins, nothing)).getClass());

        // A certified file (/Perms /DocMDP) and a signed signature field: the update is said to touch the signature.
        byte[] certified = handmade("<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [5 0 R] >> /Perms << /DocMDP 4 0 R >> >>", pages, page, "<< /Type /Sig >>",
                "<< /Type /Annot /Subtype /Widget /FT /Tx /T (name) /Rect [100 700 300 720] >>");
        assertEquals(1, count(fill(certified, values("name", "Hello")).result(), "signed or certified"), "filling a certified form is reported");
        assertEquals(0, count(fill(certified, values("other", "Hello")).result(), "signed or certified"), "a certified form that stays as it is has no such warning");
        byte[] signed = handmade("<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [5 0 R 4 0 R] /SigFlags 3 >> >>", pages,
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Annots [5 0 R 4 0 R] >>",
                "<< /Type /Annot /Subtype /Widget /FT /Sig /T (sig) /Rect [0 0 0 0] /V << /Type /Sig >> >>",
                "<< /Type /Annot /Subtype /Widget /FT /Tx /T (name) /V (Ada) /Rect [100 700 300 720] >>");
        assertEquals(1, count(flatten(signed, null).result(), "report the signature as broken"), "flattening a signed form is reported");
    }
}
