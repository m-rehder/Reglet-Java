package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.pdf.internal.PdfCrypto;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Writes the PDF/A parts: the output intent with the ICC profile, embedded attachments and the document identifier. */
final class PdfAWriter {
    /** The ids of the written attachments: the file specifications and the name tree. */
    record Attachments(List<Integer> files, int namesTree) {}

    private PdfAWriter() {}

    static boolean isRgbOutputProfile(byte[] profile) {
        return profile.length >= 128 && ascii(profile, 36, "acsp") && (ascii(profile, 12, "prtr") || ascii(profile, 12, "mntr")) && ascii(profile, 16, "RGB ");
    }

    private static boolean ascii(byte[] data, int offset, String text) {
        return Arrays.equals(data, offset, offset + 4, text.getBytes(StandardCharsets.US_ASCII), 0, 4);
    }

    static int writeOutputIntent(PdfFileWriter file, PdfWriteOptions options) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(options, "options");
        byte[] icc = options.iccProfile() != null ? options.iccProfile() : PdfIccProfile.srgb();
        int iccObject = file.reserveObject();
        file.writeStreamObject(iccObject, PdfStreamCompressor.compress(icc), "/N 3 /Filter /FlateDecode");
        int outputIntent = file.reserveObject();
        file.writeObject(outputIntent, tokens -> tokens.writeDictionary(intent -> {
            intent.writeName("Type");
            intent.writeName("OutputIntent");
            intent.writeName("S");
            intent.writeName("GTS_PDFA1");
            intent.writeName("OutputConditionIdentifier");
            intent.writeLiteralString("sRGB IEC61966-2.1");
            intent.writeName("Info");
            intent.writeLiteralString("sRGB IEC61966-2.1");
            intent.writeName("DestOutputProfile");
            intent.writeReference(iccObject);
        }));
        return outputIntent;
    }

    static Attachments writeAttachments(PdfFileWriter file, List<PdfAttachment> attachments) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(attachments, "attachments");
        List<PdfAttachment> sorted = new ArrayList<>(attachments);
        sorted.sort(Comparator.comparing(PdfAttachment::name));
        List<Integer> files = new ArrayList<>(attachments.size());
        for (PdfAttachment attachment : sorted) {
            int embedded = file.reserveObject();
            byte[] data = attachment.rawData();
            file.writeStreamObject(embedded, data, "/Type /EmbeddedFile /Subtype /" + escapeName(attachment.mimeType()) + " /Params << /Size " + data.length + " >>");
            int filespec = file.reserveObject();
            file.writeObject(filespec, tokens -> tokens.writeDictionary(spec -> {
                spec.writeName("Type");
                spec.writeName("Filespec");
                spec.writeName("F");
                spec.writeLiteralString(attachment.name());
                spec.writeName("UF");
                spec.writeLiteralString(attachment.name());
                if (attachment.description() != null && !attachment.description().isEmpty()) {
                    spec.writeName("Desc");
                    spec.writeLiteralString(attachment.description());
                }
                spec.writeName("AFRelationship");
                spec.writeName(attachment.relationship() == null || attachment.relationship().isEmpty() ? "Data" : attachment.relationship());
                spec.writeName("EF");
                spec.writeDictionary(ef -> {
                    ef.writeName("F");
                    ef.writeReference(embedded);
                    ef.writeName("UF");
                    ef.writeReference(embedded);
                });
            }));
            files.add(filespec);
        }
        int namesTree = file.reserveObject();
        file.writeObject(namesTree, tokens -> tokens.writeDictionary(tree -> {
            tree.writeName("Names");
            tree.writeArray(names -> {
                for (int i = 0; i < sorted.size(); i++) {
                    names.writeLiteralString(sorted.get(i).name());
                    names.writeReference(files.get(i));
                }
            });
        }));
        return new Attachments(files, namesTree);
    }

    /** {original, changing}: a deterministic file identifier from the metadata. */
    static byte[][] documentId(DocumentMetadata metadata) {
        Objects.requireNonNull(metadata, "metadata");
        String seed = String.join("\u001F", nullToEmpty(metadata.title()), nullToEmpty(metadata.author()), nullToEmpty(metadata.subject()),
                nullToEmpty(metadata.language()), metadata.created() != null ? roundTrip(metadata.created()) : "");
        byte[] original = Arrays.copyOf(PdfCrypto.sha256(seed.getBytes(StandardCharsets.UTF_8)), 16);
        byte[] changing = Arrays.copyOf(PdfCrypto.sha256(original), 16);
        return new byte[][] {original, changing};
    }

    private static String nullToEmpty(String value) {
        return value != null ? value : "";
    }

    /** .NET {@code DateTimeOffset.ToString("O")}: seven fraction digits and the offset as +HH:mm. */
    static String roundTrip(OffsetDateTime value) {
        String base = value.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"));
        String fraction = String.format("%07d", value.getNano() / 100);
        ZoneOffset offset = value.getOffset();
        int seconds = offset.getTotalSeconds();
        String sign = seconds < 0 ? "-" : "+";
        int absolute = Math.abs(seconds);
        return base + "." + fraction + sign + String.format("%02d:%02d", absolute / 3600, (absolute / 60) % 60);
    }

    private static String escapeName(String mimeType) {
        StringBuilder builder = new StringBuilder(mimeType.length());
        for (byte b : mimeType.getBytes(StandardCharsets.UTF_8)) {
            int value = b & 0xFF;
            if (isRegularNameCharacter(value)) {
                builder.append((char) value);
            } else {
                builder.append('#').append(String.format("%02X", value));
            }
        }
        return builder.toString();
    }

    private static boolean isRegularNameCharacter(int value) {
        return value > 32 && value < 127 && "#%()<>[]{}/*".indexOf(value) < 0;
    }
}
