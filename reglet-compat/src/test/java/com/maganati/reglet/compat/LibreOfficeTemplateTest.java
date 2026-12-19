package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.pdf.PdfPageOperations;
import com.maganati.reglet.pdf.PdfRewriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Port of LibreOfficeTemplateChecks (.NET 47c68af, a7ec507), phases 13b and 13c: real documents of other applications —
 * LibreOffice's own Writer templates (resources compat/libreoffice-templates, MPL 2.0) and documents made with Word
 * (compat/word-documents, public domain or OGL). Each is read without an unmapped drawing object, written to every format
 * (DOCX and ODT valid), and the words of its plain text survive DOCX and ODT; the Word PDFs are rewritten and a page
 * extracted with their text intact.
 */
class LibreOfficeTemplateTest {
    private static final List<String> FILES = List.of(
            "internal_idxexample.odt", "officorr_Modern_business_letter_sans_serif.docx", "officorr_Modern_business_letter_sans_serif.odt",
            "offimisc_Businesscard-with-logo.odt", "personal_CV.odt", "personal_Resume1page.odt", "styles_Default.odt",
            "wizard_agenda_3modern.docx", "wizard_agenda_3modern.odt", "wizard_fax_pri-fax_f.docx", "wizard_fax_pri-fax_f.odt",
            "wizard_report_cnt-01.odt");
    private static final List<String> WORD_FILES = List.of(
            "Consultation_response_form.odt", "NIST-Organic-Act-Feds_Template.docx", "impact-assessment-template-2023-reforms.docx",
            "impact-assessment-user-guide-jan-2025-2023-reforms.odt", "options_assessment_template_2023_reforms.docx");
    private static final List<String> WORD_PDFS = List.of(
            "Impact_assessments_in_tax_information_and_impact_notes.pdf", "bis-16-298-ia-template-user-manual.pdf");

    @Test
    void readsWritesAndReadsBackTheTemplates() throws IOException {
        List<String> paths = new java.util.ArrayList<>();
        FILES.forEach(name -> paths.add("libreoffice-templates/" + name));
        WORD_FILES.forEach(name -> paths.add("word-documents/" + name));
        for (String name : paths) {
            DocumentFormat format = name.endsWith(".docx") ? DocumentFormat.DOCX : DocumentFormat.ODT;
            byte[] source = Internals.resource(name);
            ReadResult read = DocumentReader.read(new ByteArrayInputStream(source), format);
            assertTrue(read.warnings().stream().noneMatch(warning -> warning.message().contains("drawing object")),
                    name + ": every drawing object is read: " + read.warnings());
            Map<String, Integer> words = words(text(read.document()));
            // A copy is no longer the unchanged instance: it is written from the model and the kept source parts, valid.
            if (format == DocumentFormat.DOCX) {
                List<String> copyErrors = PackageValidators.docx(Packages.write(read.document().withMetadata(read.document().metadata()), DocumentFormat.DOCX));
                assertTrue(copyErrors.isEmpty(), name + ": a changed copy is a valid DOCX: " + copyErrors.stream().limit(3).toList());
            }
            for (DocumentFormat target : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.RTF, DocumentFormat.PDF, DocumentFormat.HTML, DocumentFormat.MARKDOWN)) {
                byte[] written = Packages.write(read.document(), target);
                if (target == DocumentFormat.DOCX || target == DocumentFormat.ODT) {
                    // An unchanged document is written back byte for byte (AF07): it is what the source application wrote.
                    List<String> errors = Arrays.equals(written, source) ? List.of()
                            : target == DocumentFormat.DOCX ? PackageValidators.docx(written) : PackageValidators.odt(written);
                    assertTrue(errors.isEmpty(), name + " -> " + target + " is valid: " + errors.stream().limit(3).toList());
                    Map<String, Integer> back = words(text(Packages.read(written, target)));
                    List<String> lost = words.entrySet().stream().filter(entry -> back.getOrDefault(entry.getKey(), 0) < entry.getValue()).map(Map.Entry::getKey).toList();
                    assertTrue(lost.isEmpty(), name + " -> " + target + ": words lost: " + lost.stream().limit(10).toList());
                }
            }
        }
    }

    @Test
    void rewritesAndExtractsTheWordPdfs() throws IOException {
        for (String name : WORD_PDFS) {
            byte[] bytes = Internals.resource("word-documents/" + name);
            Map<String, Integer> words = words(text(Packages.read(bytes, DocumentFormat.PDF)));
            ByteArrayOutputStream rewritten = new ByteArrayOutputStream();
            PdfRewriter.rewrite(new ByteArrayInputStream(bytes), rewritten);
            Map<String, Integer> back = words(text(Packages.read(rewritten.toByteArray(), DocumentFormat.PDF)));
            assertTrue(words.entrySet().stream().allMatch(entry -> back.getOrDefault(entry.getKey(), 0) >= entry.getValue()), name + ": the rewritten PDF keeps its text");
            ByteArrayOutputStream first = new ByteArrayOutputStream();
            PdfPageOperations.extract(new ByteArrayInputStream(bytes), 1, 1, first);
            assertEquals(1, Packages.read(first.toByteArray(), DocumentFormat.PDF).sections().size(), name + ": the first page is extracted");
        }
    }

    private static String text(PortableDocument document) {
        return new String(Packages.write(document, DocumentFormat.TEXT), StandardCharsets.UTF_8);
    }

    private static Map<String, Integer> words(String text) {
        Map<String, Integer> words = new TreeMap<>();
        Matcher matcher = Pattern.compile("\\w+", Pattern.UNICODE_CHARACTER_CLASS).matcher(text);
        while (matcher.find()) {
            words.merge(matcher.group().toLowerCase(Locale.ROOT), 1, Integer::sum);
        }
        return words;
    }
}
