package com.maganati.reglet.compat;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** TestPackages: write a model, read it back, and change the parts of a ZIP package. */
final class Packages {
    private Packages() {}

    /** A representative document covering the model surface the readers support. */
    static PortableDocument sampleDocument() {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("A"), new TableCell("B")).withHeader(true), new TableRow(new TableCell("1"), new TableCell("2"))));
        Section section = new Section(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun("Heading")),
                new Paragraph(List.of(new TextRun("Normal "), new TextRun("bold").withBold(true))),
                Lists.list(ListKind.BULLET, List.of(new ListItem(new Paragraph(new TextRun("item"))))), table, new PageBreak()));
        return Lists.document(new DocumentMetadata().withTitle("Title").withAuthor("Author").withLanguage("en-US"), section);
    }

    static byte[] write(PortableDocument document, DocumentFormat format) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DocumentWriter.write(document, buffer, format);
            return buffer.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    static PortableDocument read(byte[] bytes, DocumentFormat format) {
        try {
            return DocumentReader.read(new ByteArrayInputStream(bytes), format).document();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    record Entry(String name, byte[] data) {}

    static List<Entry> entries(byte[] zip) {
        List<Entry> entries = new ArrayList<>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = input.getNextEntry(); entry != null; entry = input.getNextEntry()) {
                if (!entry.getName().endsWith("/")) {
                    entries.add(new Entry(entry.getName(), input.readAllBytes()));
                }
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return entries;
    }

    static List<String> names(byte[] zip) {
        return entries(zip).stream().map(Entry::name).toList();
    }

    static byte[] readPart(byte[] zip, String name) {
        return entries(zip).stream().filter(entry -> entry.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Part missing: " + name)).data();
    }

    static String readText(byte[] zip, String name) {
        return new String(readPart(zip, name), StandardCharsets.UTF_8);
    }

    static boolean hasPart(byte[] zip, String name) {
        return names(zip).contains(name);
    }

    static byte[] replacePart(byte[] zip, String name, byte[] content) {
        List<Entry> entries = new ArrayList<>();
        for (Entry entry : entries(zip)) {
            entries.add(entry.name().equals(name) ? new Entry(name, content) : entry);
        }
        return zip(entries);
    }

    static byte[] replacePart(byte[] zip, String name, String content) {
        return replacePart(zip, name, content.getBytes(StandardCharsets.UTF_8));
    }

    /** Adds one extra part; an ODF package keeps mimetype first and lists the part in its manifest. */
    static byte[] addPart(byte[] zip, String name, String content) {
        List<Entry> entries = new ArrayList<>();
        for (Entry entry : entries(zip)) {
            if (entry.name().equals("META-INF/manifest.xml")) {
                XDocument manifest = XDocument.parse(new String(entry.data(), StandardCharsets.UTF_8), true);
                String ns = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0";
                manifest.root().add(new XElement(XName.of(ns, "file-entry"), new XAttribute(XName.of(ns, "full-path"), name),
                        new XAttribute(XName.of(ns, "media-type"), name.endsWith(".xml") ? "text/xml" : "")));
                entries.add(new Entry(entry.name(), manifest.toString().getBytes(StandardCharsets.UTF_8)));
            } else {
                entries.add(entry);
            }
        }
        entries.add(new Entry(name, content.getBytes(StandardCharsets.UTF_8)));
        return zip(entries);
    }

    /** A ZIP of the entries in order; {@code mimetype} is stored, the rest deflated. */
    static byte[] zip(List<Entry> entries) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream output = new ZipOutputStream(buffer)) {
            for (Entry entry : entries) {
                ZipEntry created = new ZipEntry(entry.name());
                if (entry.name().equals("mimetype")) {
                    CRC32 crc = new CRC32();
                    crc.update(entry.data());
                    created.setMethod(ZipEntry.STORED);
                    created.setSize(entry.data().length);
                    created.setCrc(crc.getValue());
                }
                output.putNextEntry(created);
                output.write(entry.data());
                output.closeEntry();
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return buffer.toByteArray();
    }

    static byte[] zip(String... namesAndContents) {
        List<Entry> entries = new ArrayList<>();
        for (int index = 0; index < namesAndContents.length; index += 2) {
            entries.add(new Entry(namesAndContents[index], namesAndContents[index + 1].getBytes(StandardCharsets.UTF_8)));
        }
        return zip(entries);
    }
}
