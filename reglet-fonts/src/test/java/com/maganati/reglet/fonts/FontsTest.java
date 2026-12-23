package com.maganati.reglet.fonts;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.FontException;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.fonts.internal.FontEmbedding;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Ported from FontChecks (without the PDF checks) and the collection checks of EastAsianFontChecks. */
class FontsTest {
    private static final int GLYPH_COUNT = 40;

    @Test
    void readsFaceInformation() {
        FontFace face = FontFace.load(font("Probe Sans", "Bold Italic", 700, 0x21, 0, true, 78));
        assertEquals("Probe Sans", face.familyName());
        assertEquals("Bold Italic", face.styleName());
        assertEquals("ProbeSans-BoldItalic", face.postScriptName());
        assertTrue(face.weight() == 700 && face.isBold() && face.isItalic());
        assertEquals(GLYPH_COUNT, face.glyphCount());
        assertEquals("Probe Sans Bold Italic", face.toString());
        assertEquals(1000, face.unitsPerEm());
        assertEquals(800, face.ascent());
        assertEquals(200, face.descent());
    }

    @Test
    void defaultsWithoutOs2Table() {
        FontFace face = FontFace.load(font("Plain", "Regular", 400, 0x40, 0, false, 78));
        assertTrue(face.weight() == 400 && !face.isBold() && !face.isItalic());
        assertTrue(face.embedding() == FontEmbeddingPermission.INSTALLABLE && face.canEmbed() && face.allowsSubsetting());
    }

    private static FontFace withFsType(int fsType) {
        return FontFace.load(font("P", "Regular", 400, 0x40, fsType, true, 78));
    }

    @Test
    void mapsEmbeddingPermissions() {
        assertEquals(FontEmbeddingPermission.RESTRICTED, withFsType(0x0002).embedding());
        assertFalse(withFsType(0x0002).canEmbed());
        assertEquals(FontEmbeddingPermission.PREVIEW_AND_PRINT, withFsType(0x0004).embedding());
        assertEquals(FontEmbeddingPermission.EDITABLE, withFsType(0x0008).embedding());
        assertEquals(FontEmbeddingPermission.PREVIEW_AND_PRINT, withFsType(0x0006).embedding(), "least restrictive");
        assertFalse(withFsType(0x0100).allowsSubsetting());
        assertFalse(withFsType(0x0200).canEmbed());
    }

    @Test
    void reportsCharacterCoverage() {
        FontFace face = FontFace.load(font("P"));
        assertTrue(face.supports('A') && !face.supports('a'));
        assertTrue(face.canRender("ABBA"));
        assertEquals(List.of((int) 'a', 0xE4), face.missingCodePoints("AaBaä"));
    }

    @Test
    void rejectsUnsupportedAndBrokenFiles(@TempDir Path directory) {
        assertThrows(UnsupportedFeatureException.class, () -> FontFace.load(sfnt(0x4F54544F, List.<Object[]>of(new Object[] {"head", new byte[54]}))));
        assertThrows(FontException.class, () -> FontFace.load(new byte[40]));
        assertThrows(FontException.class, () -> FontFace.loadFile(directory.resolve("missing.ttf")));
        assertThrows(FontException.class, () -> FontFace.load(font("P", "Regular", 400, 0x40, 0, true, 40)), "OS/2 too short");
    }

    @Test
    void copiesInputBytes() {
        byte[] data = font("Copy");
        FontFace face = FontFace.load(data);
        Arrays.fill(data, (byte) 0);
        assertTrue(face.familyName().equals("Copy") && face.supports('A'));
    }

    @Test
    void collectionIsImmutableAndCaseInsensitive() {
        FontFace regular = FontFace.load(font("Probe"));
        FontCollection one = FontCollection.EMPTY.add(regular);
        FontCollection two = one.addDefault(regular);

        assertTrue(FontCollection.EMPTY.count() == 0 && one.count() == 1 && two.count() == 2);
        assertTrue(one.contains("PROBE"));
        assertSame(regular, one.match("probe", false, false).face());
        assertSame(regular, two.match(null, false, false).face());
        assertNull(one.match("Other", false, false));
    }

    @Test
    void rejectsDuplicateSlot() {
        FontFace regular = FontFace.load(font("Probe"));
        FontCollection collection = FontCollection.EMPTY.add(regular);
        DocumentValidationException exception = assertThrows(DocumentValidationException.class,
                () -> collection.add(FontFace.load(font("Probe"))));
        assertEquals("The family 'Probe' already has a style normal. (Parameter 'face')", exception.getMessage());
        assertEquals(2, collection.add("Probe", regular, true, false).faces("Probe").size());
    }

    @Test
    void matchesVariantsWithFallback() {
        FontFace regular = FontFace.load(font("Probe"));
        FontFace bold = FontFace.load(bold("Probe"));
        FontCollection collection = FontCollection.EMPTY.add(regular).add(bold);

        assertEquals(new FontMatch(bold, false, false), collection.match("Probe", true, false));
        assertEquals(new FontMatch(bold, false, true), collection.match("Probe", true, true));
        assertEquals(new FontMatch(regular, false, true), collection.match("Probe", false, true));
        assertEquals(new FontMatch(bold, false, false), FontCollection.EMPTY.add(bold).match("Probe", false, false));
    }

    @Test
    void fallbacksKeepTheirPlaceAndWhereFilters() {
        FontFace probe = FontFace.load(font("Probe"));
        FontFace kanji = FontFace.load(font("Kanji"));
        FontCollection fonts = FontCollection.EMPTY.addFallback(kanji).addFallback(probe).addFallback(FontFace.load(bold("kanji")));
        assertEquals(List.of("Kanji", "Probe"), fonts.fallbackFamilies());
        FontCollection kept = fonts.where(face -> !face.familyName().equals("Probe"));
        assertEquals(List.of("Kanji"), kept.fallbackFamilies());
        assertEquals(2, kept.count());
    }

    @Test
    void embeddingSkipsRestrictedFaces() {
        FontCollection fonts = FontCollection.EMPTY
                .add(FontFace.load(font("B")))
                .add(FontFace.load(font("A", "Regular", 400, 0x40, 0x0002, true, 78)));
        List<String> messages = new ArrayList<>();
        List<FontEmbedding.Selected> selected = FontEmbedding.select(fonts, List.of("b", "a", "missing"), messages::add);
        assertEquals(1, selected.size());
        assertEquals("b", selected.get(0).family());
        assertEquals(List.of("Font 'a' (Regular) is not embedded: its licence does not allow it."), messages);
    }

    @Test
    void loadsDirectoryDeterministically(@TempDir Path directory) throws Exception {
        Files.write(directory.resolve("b-bold.ttf"), bold("Dir"));
        Files.write(directory.resolve("a-regular.ttf"), font("Dir"));
        Files.writeString(directory.resolve("readme.txt"), "no font");

        FontCollection collection = FontCollection.fromDirectory(directory);
        assertEquals(2, collection.count());
        assertEquals(List.of("Dir"), List.copyOf(collection.families()));
        assertEquals(List.of("Regular", "Bold"), collection.faces("Dir").stream().map(FontFace::styleName).toList());

        // Light, Condensed and Regular all claim "normal" (as in a macOS .ttc): the directory still loads, and the
        // weight closest to 400 with a plain style name wins, not the first file. The same for bold.
        Files.write(directory.resolve("0-light.ttf"), font("Dir", "Light", 300, 0x40, 0, true, 78));
        Files.write(directory.resolve("1-condensed.ttf"), font("Dir", "Condensed", 400, 0x40, 0, true, 78));
        Files.write(directory.resolve("2-semibold.ttf"), font("Dir", "Semibold", 600, 0x20, 0, true, 78));
        assertEquals(List.of("Regular", "Bold"), FontCollection.fromDirectory(directory).faces("Dir").stream().map(FontFace::styleName).toList());
        assertEquals(List.of("Regular", "Bold"), FontCollection.fromDirectories(List.of(directory.toString())).faces("Dir").stream().map(FontFace::styleName).toList(),
                "fromSystem chooses the same way");

        // A corrupted file and a CFF font (as in every macOS font directory) are skipped, the others stay.
        Files.write(directory.resolve("3-broken.ttf"), new byte[] {1, 2, 3, 4});
        Files.write(directory.resolve("4-cff.ttf"), new byte[] {'O', 'T', 'T', 'O', 0, 0, 0, 0, 0, 0, 0, 0});
        assertEquals(List.of("Regular", "Bold"), FontCollection.fromDirectory(directory).faces("Dir").stream().map(FontFace::styleName).toList(),
                "unusable files are skipped");

        // When no font file can be read at all (no permission), that is an error, not an empty collection.
        Path locked = Files.createDirectory(directory.resolve("locked"));
        Path file = Files.write(locked.resolve("a.ttf"), font("Locked"));
        if (locked.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(file, java.util.Set.of());
            try {
                if (!Files.isReadable(file)) {
                    assertThrows(FontException.class, () -> FontCollection.fromDirectory(locked));
                }
            } finally {
                Files.setPosixFilePermissions(file, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            }
        }
    }

    @Test
    void loadsSystemDirectoriesRecursively(@TempDir Path root) throws Exception {
        Path sub = Files.createDirectory(root.resolve("sub"));
        Files.write(root.resolve("one.ttf"), font("SysOne"));
        Files.write(sub.resolve("two.ttf"), bold("SysTwo"));
        Files.write(sub.resolve("broken.ttf"), new byte[] {1, 2, 3, 4});
        Files.writeString(sub.resolve("readme.txt"), "no font");

        FontCollection collection = FontCollection.fromDirectories(List.of(root.toString(), root.toString(), sub.toString()));
        assertEquals(2, collection.count());
        assertEquals(List.of("SysOne", "SysTwo"), List.copyOf(collection.families()));
    }

    @Test
    void installedFontsAreReadWhenNeeded(@TempDir Path directory) throws Exception {
        Path single = Files.write(directory.resolve("one.ttf"), font("One"));
        Path several = Files.write(directory.resolve("more.ttc"), collection(font("Two"), bold("Three")));
        FontCollection installed = FontCollection.fromDirectories(List.of(directory.toString()));
        FontCollection loaded = FontCollection.fromDirectory(directory);

        // Keeping the data of every installed font filled the heap: the data is the file's, or the one font's of a collection.
        FontFace three = installed.faces("Three").getFirst();
        assertTrue(three.isBold() && three.supports('A'));
        assertArrayEquals(FontFace.loadFile(several, "Three").data(), three.data());
        assertArrayEquals(Files.readAllBytes(single), installed.faces("One").getFirst().data());

        // A directory given by the caller may go after loading; an installed font that went is an error of its own.
        Files.delete(several);
        assertEquals("Two", FontFace.load(loaded.faces("Two").getFirst().data()).familyName());
        assertThrows(FontException.class, () -> installed.faces("Two").getFirst().data());
    }

    @Test
    void collectionFontsLoadByFamily(@TempDir Path directory) throws Exception {
        byte[] ttc = collection(font("LatinSans"), font("LatinSans UI"), font("KanjiSans"));
        assertEquals(List.of("LatinSans", "LatinSans UI", "KanjiSans"),
                FontFace.loadCollection(ttc).stream().map(FontFace::familyName).toList());
        assertEquals("LatinSans", FontFace.load(ttc).familyName());
        FontFace picked = FontFace.load(ttc, "latinsans ui");
        assertEquals("LatinSans UI", picked.familyName());
        assertTrue(picked.data().length < ttc.length / 2);
        assertArrayEquals(new byte[] {0, 1, 0, 0}, Arrays.copyOf(picked.data(), 4));
        assertEquals("LatinSans UI", FontFace.load(picked.data()).familyName());

        FontException missing = assertThrows(FontException.class, () -> FontFace.load(ttc, "Missing"));
        assertTrue(missing.getMessage().contains("KanjiSans"), missing.getMessage());

        Files.write(directory.resolve("fonts.ttc"), ttc);
        FontCollection fonts = FontCollection.fromDirectory(directory);
        assertTrue(fonts.contains("LatinSans UI") && fonts.contains("KanjiSans"));
    }

    @Test
    void hostileCollectionsAreRejected() {
        // A font whose 4 000 table records all point at one 1 MB region would take 4 GB as a copy of its own.
        ByteBuffer big = ByteBuffer.allocate(12 + 4 + 12 + (4000 * 16) + (1 << 20));
        big.put("ttcf".getBytes(StandardCharsets.US_ASCII)).putInt(0x00010000).putInt(1).putInt(16);
        big.putInt(16, 0x00010000).putShort(20, (short) 4000);
        int region = 16 + 12 + (4000 * 16);
        for (int table = 0; table < 4000; table++) {
            int record = 16 + 12 + (table * 16);
            big.putInt(record, 0x41414141 + table).putInt(record + 8, region).putInt(record + 12, 1 << 20);
        }
        assertThrows(FontException.class, () -> FontFace.load(big.array()));
        assertThrows(FontException.class, () -> FontFace.loadCollection(big.array()));

        byte[] many = collection(font("LatinSans"));
        ByteBuffer.wrap(many).putInt(8, 100_000);
        assertThrows(FontException.class, () -> FontFace.loadCollection(many));

        // Only the chosen font is read: a broken font later in the collection does not stop the first or a named one.
        byte[] broken = collection(font("LatinSans"), font("LatinSans"));
        ByteBuffer.wrap(broken).putInt(16, broken.length - 12);
        assertEquals("LatinSans", FontFace.load(broken).familyName());
        assertEquals("LatinSans", FontFace.load(broken, "LatinSans").familyName());
    }

    @Test
    void readsCodePageRangeAndCmapFormat4() {
        TrueTypeFont font = TrueTypeFont.load(font("P", "Regular", 400, 0x40, 0, true, 86));
        assertFalse(font.isEastAsian(), "version 0 has no code page range");
        assertEquals(3, font.glyphId('A'));
        assertEquals(500, font.advanceWidth(3));
        int[] count = {0};
        font.forEachMapping((codePoint, glyph) -> ++count[0] < 3);
        assertEquals(3, count[0], "the visitor stops the enumeration");

        // cmap format 4 (as SyntheticTrueTypeFont.Cmap4): 'A' → glyph 3 through idRangeOffset, then the 0xFFFF segment.
        ByteBuffer cmap = ByteBuffer.allocate(46);
        cmap.putShort(2, (short) 1).putShort(4, (short) 3).putShort(6, (short) 1).putInt(8, 12);
        cmap.putShort(12, (short) 4).putShort(14, (short) 34).putShort(18, (short) 4);
        cmap.putShort(26, (short) 'A').putShort(28, (short) 0xFFFF).putShort(32, (short) 'A').putShort(34, (short) 0xFFFF);
        cmap.putShort(38, (short) 1).putShort(40, (short) 4).putShort(44, (short) 3);
        TrueTypeFont four = TrueTypeFont.load(sfnt(0x00010000, baseTables("P", "Regular", cmap.array())));
        assertEquals(3, four.glyphId('A'));
        assertEquals(0, four.glyphId('B'));
    }

    @Test
    void readsEverySegmentOfCmapFormat4() {
        // '0'–'9' → 10–19 by the delta, 'A'–'C' → 3, 0, 5 by the glyph array, U+0410–U+0412 → 20–22, then the 0xFFFF segment.
        int[] words = {
            0, 1, 3, 1, 0, 12, // one subtable at offset 12
            4, 54, 0, 8, 0, 0, 0,
            0x39, 0x43, 0x412, 0xFFFF, 0,
            0x30, 0x41, 0x410, 0xFFFF,
            10 - 0x30, 0, 20 - 0x410, 1,
            0, 6, 0, 0,
            3, 0, 5
        };
        ByteBuffer cmap = ByteBuffer.allocate(words.length * 2);
        for (int word : words) {
            cmap.putShort((short) word);
        }

        TrueTypeFont font = TrueTypeFont.load(sfnt(0x00010000, baseTables("P", "Regular", cmap.array())));
        TreeMap<Integer, Integer> expected = new TreeMap<>();
        for (int digit = 0; digit < 10; digit++) {
            expected.put('0' + digit, 10 + digit);
        }

        expected.put((int) 'A', 3);
        expected.put((int) 'C', 5);
        expected.put(0x410, 20);
        expected.put(0x411, 21);
        expected.put(0x412, 22);

        List<String> mappings = new ArrayList<>();
        font.forEachMapping((codePoint, glyph) -> mappings.add(codePoint + "=" + glyph));
        assertEquals(expected.entrySet().stream().map(Object::toString).toList(), mappings);
        // A single lookup gives the same for every code point, in the gaps and outside the plane too.
        for (int codePoint = -1; codePoint <= 0x10001; codePoint++) {
            assertEquals(expected.getOrDefault(codePoint, 0), font.glyphId(codePoint));
        }
    }

    // ---- Synthetic fonts ------------------------------------------------------------------------

    private static byte[] font(String family) {
        return font(family, "Regular", 400, 0x40, 0, true, 78);
    }

    private static byte[] bold(String family) {
        return font(family, "Bold", 700, 0x20, 0, true, 78);
    }

    /** A glyf-based font with 40 empty glyphs; cmap (format 12): 'A'–'D' → 3–6, '0'–'9' → 10–19, '.' → 20, '•' → 21. */
    private static byte[] font(String family, String style, int weight, int fsSelection, int fsType, boolean withOs2, int os2Length) {
        TreeMap<Integer, Integer> mappings = new TreeMap<>();
        for (char c = 'A'; c <= 'D'; c++) {
            mappings.put((int) c, 3 + c - 'A');
        }
        for (int digit = 0; digit < 10; digit++) {
            mappings.put('0' + digit, 10 + digit);
        }
        mappings.put((int) '.', 20);
        mappings.put((int) '•', 21);
        ByteBuffer cmap = ByteBuffer.allocate(28 + mappings.size() * 12);
        cmap.putShort(2, (short) 1).putShort(4, (short) 3).putShort(6, (short) 10).putInt(8, 12);
        cmap.putShort(12, (short) 12).putInt(16, 16 + mappings.size() * 12).putInt(24, mappings.size());
        int group = 28;
        for (var mapping : mappings.entrySet()) {
            cmap.putInt(group, mapping.getKey()).putInt(group + 4, mapping.getKey()).putInt(group + 8, mapping.getValue());
            group += 12;
        }

        List<Object[]> tables = baseTables(family, style, cmap.array());
        if (withOs2) {
            ByteBuffer os2 = ByteBuffer.allocate(os2Length);
            if (os2Length >= 64) {
                os2.putShort(4, (short) weight).putShort(8, (short) fsType).putShort(62, (short) fsSelection);
            }
            tables.add(new Object[] {"OS/2", os2.array()});
        }
        return sfnt(0x00010000, tables);
    }

    private static List<Object[]> baseTables(String family, String style, byte[] cmap) {
        // Glyph 0 is empty, the others are 12 bytes each (header without contours); loca in long format.
        ByteBuffer loca = ByteBuffer.allocate((GLYPH_COUNT + 1) * 4);
        for (int i = 1; i <= GLYPH_COUNT; i++) {
            loca.putInt(i * 4, (i - 1) * 12);
        }
        ByteBuffer head = ByteBuffer.allocate(54);
        head.putShort(18, (short) 1000).putShort(38, (short) -200).putShort(40, (short) 600).putShort(42, (short) 800).putShort(50, (short) 1);
        ByteBuffer hhea = ByteBuffer.allocate(36);
        hhea.putShort(4, (short) 800).putShort(6, (short) -200).putShort(34, (short) GLYPH_COUNT);
        ByteBuffer maxp = ByteBuffer.allocate(6);
        maxp.putShort(4, (short) GLYPH_COUNT);
        ByteBuffer hmtx = ByteBuffer.allocate(GLYPH_COUNT * 4);
        for (int i = 0; i < GLYPH_COUNT; i++) {
            hmtx.putShort(i * 4, (short) 500);
        }

        List<Object[]> tables = new ArrayList<>();
        tables.add(new Object[] {"head", head.array()});
        tables.add(new Object[] {"hhea", hhea.array()});
        tables.add(new Object[] {"maxp", maxp.array()});
        tables.add(new Object[] {"hmtx", hmtx.array()});
        tables.add(new Object[] {"name", names(family, style)});
        tables.add(new Object[] {"cmap", cmap});
        tables.add(new Object[] {"glyf", new byte[(GLYPH_COUNT - 1) * 12]});
        tables.add(new Object[] {"loca", loca.array()});
        return tables;
    }

    /** name table with family (1), style (2) and PostScript name (6), Windows/Unicode. */
    private static byte[] names(String family, String style) {
        String postScript = family.replace(" ", "") + (style.equals("Regular") ? "" : "-" + style.replace(" ", ""));
        byte[][] texts = {family.getBytes(StandardCharsets.UTF_16BE), style.getBytes(StandardCharsets.UTF_16BE), postScript.getBytes(StandardCharsets.UTF_16BE)};
        int[] ids = {1, 2, 6};
        int storage = 6 + texts.length * 12;
        ByteBuffer header = ByteBuffer.allocate(storage);
        header.putShort(2, (short) texts.length).putShort(4, (short) storage);
        ByteArrayOutputStream strings = new ByteArrayOutputStream();
        for (int i = 0; i < texts.length; i++) {
            int record = 6 + i * 12;
            header.putShort(record, (short) 3).putShort(record + 2, (short) 1).putShort(record + 4, (short) 0x409)
                    .putShort(record + 6, (short) ids[i]).putShort(record + 8, (short) texts[i].length).putShort(record + 10, (short) strings.size());
            strings.writeBytes(texts[i]);
        }
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        result.writeBytes(header.array());
        result.writeBytes(strings.toByteArray());
        return result.toByteArray();
    }

    /** An sfnt file of the tables ({tag, bytes}) in their order. */
    private static byte[] sfnt(int version, List<Object[]> tables) {
        int size = 12 + tables.size() * 16 + tables.stream().mapToInt(table -> ((byte[]) table[1]).length).sum();
        ByteBuffer font = ByteBuffer.allocate(size);
        font.putInt(0, version).putShort(4, (short) tables.size());
        int offset = 12 + tables.size() * 16;
        for (int i = 0; i < tables.size(); i++) {
            byte[] data = (byte[]) tables.get(i)[1];
            int record = 12 + i * 16;
            font.put(record, ((String) tables.get(i)[0]).getBytes(StandardCharsets.US_ASCII));
            font.putInt(record + 8, offset).putInt(record + 12, data.length);
            font.put(offset, data);
            offset += data.length;
        }
        return font.array();
    }

    /** A TrueType collection of the fonts: its header, then each font with its table offsets from the start of the file. */
    private static byte[] collection(byte[]... fonts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.writeBytes(new byte[12 + 4 * fonts.length]);
        int[] offsets = new int[fonts.length];
        for (int index = 0; index < fonts.length; index++) {
            int start = output.size();
            offsets[index] = start;
            ByteBuffer font = ByteBuffer.wrap(fonts[index].clone());
            for (int table = 0; table < font.getShort(4); table++) {
                int record = 12 + table * 16 + 8;
                font.putInt(record, font.getInt(record) + start);
            }
            output.writeBytes(font.array());
            while (output.size() % 4 != 0) {
                output.write(0);
            }
        }
        ByteBuffer result = ByteBuffer.wrap(output.toByteArray());
        result.put(0, "ttcf".getBytes(StandardCharsets.US_ASCII)).putInt(4, 0x00010000).putInt(8, fonts.length);
        for (int index = 0; index < offsets.length; index++) {
            result.putInt(12 + 4 * index, offsets[index]);
        }
        return result.array();
    }
}
