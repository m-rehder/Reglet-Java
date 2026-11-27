package com.maganati.reglet.docx;

import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.fonts.internal.FontEmbedding;
import com.maganati.reglet.internal.FontFamilies;
import com.maganati.reglet.internal.FontUsage;
import com.maganati.reglet.internal.OpcPackageWriter;
import com.maganati.reglet.internal.OpcRelationship;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Embeds fonts in a DOCX: {@code word/fontTable.xml} names them, the files are obfuscated ({@code .odttf}, ECMA-376
 * Part 2, 17.8.1) with the GUID of their {@code w:fontKey}.
 */
final class DocxFontEmbedding {
    static final String FONT_TABLE_PART = "word/fontTable.xml";
    private static final String FONT_TABLE_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.fontTable+xml";
    private static final String FONT_TABLE_RELATIONSHIP = DocxConstants.RELATIONSHIPS + "/fontTable";
    private static final String FONT_RELATIONSHIP = DocxConstants.RELATIONSHIPS + "/font";
    private static final String OBFUSCATED_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.obfuscatedFont";
    private static final String WML = DocxConstants.WORDPROCESSING_ML;

    private DocxFontEmbedding() {}

    private record Embedded(String family, FontFace face, String id, String key) {}

    /** Writes the font parts; returns false when nothing was embedded. */
    static boolean embed(OpcPackageWriter opc, PortableDocument document, FontCollection fonts, int[] next, UnsupportedFeatureHandler handler) {
        if (document.sourcePackage() != null && document.sourcePackage().length > 0) {
            // shortcut: the font table of a source package stays as it is; embedding applies to documents built in memory.
            handler.report("DOCX: fonts are not embedded in a document that adopts a source package.");
            return false;
        }

        List<FontEmbedding.Selected> faces = FontEmbedding.select(fonts, FontUsage.families(document), message -> handler.report("DOCX: " + message));
        if (faces.isEmpty()) {
            return false;
        }

        opc.addDefault("odttf", OBFUSCATED_CONTENT_TYPE);
        opc.addOverride("/" + FONT_TABLE_PART, FONT_TABLE_CONTENT_TYPE);
        opc.addRelationship(DocxConstants.DOCUMENT_PART, new OpcRelationship("rId" + next[0]++, FONT_TABLE_RELATIONSHIP, "fontTable.xml"));

        List<Embedded> entries = new ArrayList<>();
        for (int index = 0; index < faces.size(); index++) {
            String family = faces.get(index).family();
            FontFace face = faces.get(index).face();
            // Deterministic key: the same document gives the same bytes.
            String key = NetGuid.fromBytesBraced(md5((family + "|" + face.postScriptName() + "|" + index).getBytes(StandardCharsets.UTF_8)));
            String id = "rId" + (index + 1);
            String name = "fonts/font" + (index + 1) + ".odttf";
            opc.addBinaryPart("word/" + name, obfuscate(face.data(), key));
            opc.addRelationship(FONT_TABLE_PART, new OpcRelationship(id, FONT_RELATIONSHIP, name));
            entries.add(new Embedded(family, face, id, key));
        }

        Map<String, List<Embedded>> groups = new LinkedHashMap<>();
        for (Embedded entry : entries) {
            groups.computeIfAbsent(entry.family().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(entry);
        }

        opc.writeXmlPart(FONT_TABLE_PART, writer -> {
            writer.writeStartElement("w", "fonts", WML);
            writer.writeAttributeString("xmlns", "r", null, DocxConstants.RELATIONSHIPS);
            for (List<Embedded> group : groups.values()) {
                writer.writeStartElement("w", "font", WML);
                writer.writeAttributeString("w", "name", WML, FontFamilies.resolve(group.get(0).family()).name());
                // CT_Font: embedRegular, embedBold, embedItalic, embedBoldItalic in this order.
                Object[][] kinds = { { false, false, "embedRegular" }, { true, false, "embedBold" }, { false, true, "embedItalic" }, { true, true, "embedBoldItalic" } };
                for (Object[] kind : kinds) {
                    Embedded entry = null;
                    for (Embedded candidate : group) {
                        if (candidate.face().isBold() == (boolean) kind[0] && candidate.face().isItalic() == (boolean) kind[1]) {
                            entry = candidate;
                            break;
                        }
                    }
                    if (entry == null) {
                        continue;
                    }

                    writer.writeStartElement("w", (String) kind[2], WML);
                    writer.writeAttributeString("r", "id", DocxConstants.RELATIONSHIPS, entry.id());
                    writer.writeAttributeString("w", "fontKey", WML, entry.key().toUpperCase(Locale.ROOT));
                    writer.writeEndElement();
                }
                writer.writeEndElement();
            }
            writer.writeEndElement();
        });
        return true;
    }

    private static byte[] md5(byte[] data) {
        try {
            return MessageDigest.getInstance("MD5").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** XORs the first 32 bytes with the GUID bytes in reverse order of its string form ({@code key} as "B" text). */
    static byte[] obfuscate(byte[] data, String key) {
        String hex = key.replace("{", "").replace("}", "").replace("-", "");
        byte[] keyBytes = new byte[16];
        for (int index = 0; index < 16; index++) {
            keyBytes[15 - index] = (byte) Integer.parseInt(hex.substring(index * 2, index * 2 + 2), 16);
        }

        byte[] result = data.clone();
        for (int index = 0; index < Math.min(32, result.length); index++) {
            result[index] ^= keyBytes[index % 16];
        }
        return result;
    }
}
