package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.AlignmentTab;
import com.maganati.reglet.AlignmentTabRelativeTo;
import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TabStopAlignment;
import com.maganati.reglet.TabStopLeader;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Ports of ApiSurfaceChecks, AlignmentTabChecks and AccessibilityChecks. */
class LayoutAndApiTest {
    // --- ApiSurfaceChecks ----------------------------------------------------------------------------------------

    /** The serialization types the public API must not expose (C#: System.Xml, System.IO.Packaging, System.IO.Compression, System.Text.Json). */
    private static final List<String> FORBIDDEN = List.of("javax.xml.", "org.w3c.", "org.xml.", "java.util.zip.");

    @Test
    void publicApiExposesNoSerializationTypes() throws IOException, URISyntaxException {
        List<String> violations = new ArrayList<>();
        for (Class<?> anchor : List.of(PortableDocument.class, DocumentFormat.class)) {
            Path root = Path.of(anchor.getProtectionDomain().getCodeSource().getLocation().toURI());
            String packagePath = anchor.getPackageName().replace('.', '/');
            // target/classes under `mvn test`, the module JAR under `mvn verify`.
            try (FileSystem jar = Files.isDirectory(root) ? null : FileSystems.newFileSystem(root);
                    Stream<Path> files = Files.list(jar == null ? root.resolve(packagePath) : jar.getPath(packagePath))) {
                for (Path file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                    Class<?> type;
                    try {
                        type = Class.forName(anchor.getPackageName() + "." + file.getFileName().toString().replace(".class", ""), false, anchor.getClassLoader());
                    } catch (ClassNotFoundException exception) {
                        throw new IllegalStateException(exception);
                    }
                    if (Modifier.isPublic(type.getModifiers())) {
                        checkType(type, violations);
                    }
                }
            }
        }
        assertEquals(List.of(), violations);
    }

    private static void checkType(Class<?> type, List<String> violations) {
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (Modifier.isPublic(constructor.getModifiers())) {
                for (Type parameter : constructor.getGenericParameterTypes()) {
                    check(parameter, type.getName() + ".<init>", violations);
                }
            }
        }
        for (Method method : type.getDeclaredMethods()) {
            if (Modifier.isPublic(method.getModifiers()) && !method.isSynthetic()) {
                check(method.getGenericReturnType(), type.getName() + "." + method.getName() + " (return)", violations);
                for (Type parameter : method.getGenericParameterTypes()) {
                    check(parameter, type.getName() + "." + method.getName(), violations);
                }
            }
        }
        for (Field field : type.getDeclaredFields()) {
            if (Modifier.isPublic(field.getModifiers())) {
                check(field.getGenericType(), type.getName() + "." + field.getName(), violations);
            }
        }
    }

    private static void check(Type type, String context, List<String> violations) {
        if (type instanceof ParameterizedType parameterized) {
            check(parameterized.getRawType(), context, violations);
            for (Type argument : parameterized.getActualTypeArguments()) {
                check(argument, context, violations);
            }
        } else if (type instanceof WildcardType wildcard) {
            Stream.concat(Stream.of(wildcard.getUpperBounds()), Stream.of(wildcard.getLowerBounds())).forEach(bound -> check(bound, context, violations));
        } else if (type instanceof Class<?> raw) {
            Class<?> element = raw;
            while (element.isArray()) {
                element = element.getComponentType();
            }
            String name = element.getName();
            if (FORBIDDEN.stream().anyMatch(name::startsWith)) {
                violations.add(context + " uses " + name);
            }
        }
    }

    // --- AlignmentTabChecks --------------------------------------------------------------------------------------

    private static PortableDocument tabDocument() {
        Paragraph footer = new Paragraph(List.of(new TextRun("left"), new AlignmentTab(TabStopAlignment.CENTER), new TextRun("Middle"),
                new AlignmentTab(TabStopAlignment.RIGHT, TabStopLeader.DOT, AlignmentTabRelativeTo.MARGIN), new TextRun("right")));
        Paragraph body = new Paragraph(List.of(new TextRun("Chapter"), new AlignmentTab(TabStopAlignment.RIGHT, TabStopLeader.NONE, AlignmentTabRelativeTo.INDENT), new TextRun("7")))
                .withStyle(new ParagraphStyle().withLeftIndent(Length.fromPoints(36)).withRightIndent(Length.fromPoints(18)));
        return new PortableDocument(new DocumentMetadata(), new Section(body).withFooter(new HeaderFooter(footer)));
    }

    @Test
    void rejectsInvalidTabs() {
        assertThrows(IllegalArgumentException.class, () -> new AlignmentTab(TabStopAlignment.DECIMAL));
        assertThrows(NullPointerException.class, () -> new AlignmentTab(TabStopAlignment.LEFT, null, AlignmentTabRelativeTo.MARGIN)); // C#: undefined enum values
        assertThrows(NullPointerException.class, () -> new AlignmentTab(TabStopAlignment.LEFT, TabStopLeader.NONE, null));
    }

    @Test
    void roundTripsAlignmentTabsInDocx() throws IOException {
        byte[] bytes = Packages.write(tabDocument(), DocumentFormat.DOCX);
        String footerXml = Packages.readText(bytes, "word/footer1.xml");
        assertTrue(footerXml.contains("w:alignment=\"center\"") && footerXml.contains("w:alignment=\"right\"") && footerXml.contains("w:leader=\"dot\"")
                && footerXml.contains("w:relativeTo=\"margin\""), footerXml);
        assertTrue(Packages.readText(bytes, "word/document.xml").contains("w:relativeTo=\"indent\""));
        ReadResult read = DocumentReader.read(new ByteArrayInputStream(bytes), DocumentFormat.DOCX);
        assertTrue(read.warnings().stream().noneMatch(warning -> warning.message().toLowerCase().contains("alignment tab")));
        Paragraph footer = (Paragraph) read.document().sections().get(0).footer().blocks().get(0);
        List<AlignmentTab> tabs = footer.inlines().stream().filter(AlignmentTab.class::isInstance).map(AlignmentTab.class::cast).toList();
        assertTrue(tabs.size() == 2 && tabs.get(0).alignment() == TabStopAlignment.CENTER && tabs.get(1).alignment() == TabStopAlignment.RIGHT
                && tabs.get(1).leader() == TabStopLeader.DOT && tabs.get(1).relativeTo() == AlignmentTabRelativeTo.MARGIN);
        assertEquals(List.of("left", "|", "Middle", "|", "right"), footer.inlines().stream().map(inline -> inline instanceof TextRun run ? run.text() : "|").toList());
        Paragraph body = (Paragraph) read.document().sections().get(0).blocks().get(0);
        assertEquals(AlignmentTabRelativeTo.INDENT, body.inlines().stream().filter(AlignmentTab.class::isInstance).map(AlignmentTab.class::cast).findFirst().orElseThrow().relativeTo());
    }

    @Test
    void writesTabStopsInOdtAndPdf() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(tabDocument(), buffer, DocumentFormat.ODT);
        assertFalse(result.hasWarnings(), result.warnings().toString());
        // A4 with 1 inch margins: 595.276 - 144 = 451.276 pt of text; the footer paragraph stands at the margin.
        String styles = Packages.readText(buffer.toByteArray(), "styles.xml");
        assertTrue(styles.contains("style:position=\"225.64pt\"") && styles.contains("style:type=\"center\""), styles);
        assertTrue(styles.contains("style:position=\"451.28pt\"") && styles.contains("style:type=\"right\"") && styles.contains("style:leader-text=\".\""));
        assertEquals(3, styles.split("<text:tab", -1).length, "two tabs in the footer");
        // The body paragraph is relative to its indents: right edge 451.276 - 18, counted from the indent 36 in ODF.
        assertTrue(Packages.readText(buffer.toByteArray(), "content.xml").contains("style:position=\"397.28pt\""));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        assertFalse(DocumentWriter.write(tabDocument(), pdf, DocumentFormat.PDF).hasWarnings());
        String text = String.join("\n", DocumentReader.readPdfPages(new ByteArrayInputStream(pdf.toByteArray())));
        assertTrue(text.contains("left") && text.contains("right") && text.contains("Chapter"), text);
    }

    // --- AccessibilityChecks -------------------------------------------------------------------------------------

    private static PortableDocument accessibleSample() {
        ImageBlock image = new ImageBlock(TestImages.rgbPng(4, 4, 10, 20, 30), ImageMediaType.PNG).withAltText("Chart");
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("Header")).withHeader(true), new TableRow(new TableCell("Value"))));
        Section section = new Section(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun("Title")), new Paragraph(new TextRun("Text")), table, image))
                .withHeader(new HeaderFooter(new Paragraph(new TextRun("Header"))));
        return new PortableDocument(new DocumentMetadata().withTitle("Accessible").withLanguage("de-DE"), List.of(section));
    }

    @Test
    void pdfHasStructureTree() {
        byte[] bytes = Packages.write(accessibleSample(), DocumentFormat.PDF);
        String latin = new String(bytes, StandardCharsets.ISO_8859_1);
        for (String expected : List.of("/StructTreeRoot ", "/MarkInfo <</Marked true >>", "/ViewerPreferences <</DisplayDocTitle true >>", "/Lang (de-DE)", "/ParentTree ",
                "/ParentTreeNextKey ", "/StructParents 0", "/Alt (Chart)", "/Type /Metadata /Subtype /XML", "<pdf:Producer>Reglet</pdf:Producer>",
                "<dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">Accessible</rdf:li></rdf:Alt></dc:title>", "<dc:language><rdf:Bag><rdf:li>de-DE</rdf:li></rdf:Bag></dc:language>")) {
            assertTrue(latin.contains(expected), expected);
        }
        for (String role : List.of("Document", "P", "H1", "Table", "TR", "TH", "TD", "Figure")) {
            assertTrue(latin.contains("/S /" + role + " "), role);
        }
        String content = PdfStreams.decompress(bytes);
        for (String expected : List.of("/H1 <</MCID 0>> BDC\n", "/P <</MCID ", "/Figure <</MCID ", "/Artifact BMC\n", "EMC\n")) {
            assertTrue(content.contains(expected), expected);
        }
    }

    @Test
    void docxAndOdtHaveAccessibilityAttributes() {
        byte[] docx = Packages.write(accessibleSample(), DocumentFormat.DOCX);
        String document = Packages.readText(docx, "word/document.xml");
        assertTrue(document.contains("<w:pStyle w:val=\"Heading1\"") && document.contains("<w:tblHeader") && document.contains("descr=\"Chart\""));
        assertTrue(Packages.readText(docx, "word/styles.xml").contains("<w:lang w:val=\"de-DE\""));
        byte[] odt = Packages.write(accessibleSample(), DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        assertTrue(content.contains("text:outline-level=\"1\"") && content.contains("table:table-header-rows") && content.contains("<svg:title"));
        String styles = Packages.readText(odt, "styles.xml");
        assertTrue(styles.contains("fo:language=\"de\"") && styles.contains("fo:country=\"DE\""));
    }
}
