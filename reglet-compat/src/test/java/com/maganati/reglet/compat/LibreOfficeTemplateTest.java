package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Port of LibreOfficeTemplateChecks (.NET 47c68af), phase 13c: LibreOffice's own Writer templates (resources
 * compat/libreoffice-templates, MPL 2.0). Each is read without an unmapped drawing object, written to every format, and the
 * words of its plain text survive DOCX and ODT.
 */
class LibreOfficeTemplateTest {
    private static final List<String> FILES = List.of(
            "internal_idxexample.odt", "officorr_Modern_business_letter_sans_serif.docx", "officorr_Modern_business_letter_sans_serif.odt",
            "offimisc_Businesscard-with-logo.odt", "personal_CV.odt", "personal_Resume1page.odt", "styles_Default.odt",
            "wizard_agenda_3modern.docx", "wizard_agenda_3modern.odt", "wizard_fax_pri-fax_f.docx", "wizard_fax_pri-fax_f.odt",
            "wizard_report_cnt-01.odt");

    @Test
    void readsWritesAndReadsBackTheTemplates() throws IOException {
        for (String name : FILES) {
            DocumentFormat format = name.endsWith(".docx") ? DocumentFormat.DOCX : DocumentFormat.ODT;
            ReadResult read = DocumentReader.read(new ByteArrayInputStream(Internals.resource("libreoffice-templates/" + name)), format);
            assertTrue(read.warnings().stream().noneMatch(warning -> warning.message().contains("drawing object")),
                    name + ": every drawing object is read: " + read.warnings());
            Map<String, Integer> words = words(text(read.document()));
            for (DocumentFormat target : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.RTF, DocumentFormat.PDF, DocumentFormat.HTML, DocumentFormat.MARKDOWN)) {
                byte[] written = Packages.write(read.document(), target);
                if (target == DocumentFormat.DOCX || target == DocumentFormat.ODT) {
                    Map<String, Integer> back = words(text(Packages.read(written, target)));
                    List<String> lost = words.entrySet().stream().filter(entry -> back.getOrDefault(entry.getKey(), 0) < entry.getValue()).map(Map.Entry::getKey).toList();
                    assertTrue(lost.isEmpty(), name + " -> " + target + ": words lost: " + lost.stream().limit(10).toList());
                }
            }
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
