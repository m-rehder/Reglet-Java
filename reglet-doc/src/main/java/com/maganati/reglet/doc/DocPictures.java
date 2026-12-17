package com.maganati.reglet.doc;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageConversion;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.internal.ReaderGuard;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Pictures as RTF {@code \pict} groups: in-line pictures (a PICF in the Data stream followed by an OfficeArt BLIP) and
 * floating ones (a shape anchored at a CP, whose BLIP is in the drawing group's store). PNG, JPEG, EMF and WMF pass as
 * they are; DIB and TIFF become PNG; what cannot be shown is reported.
 */
final class DocPictures {
    private static final int MAX_RECORDS = 100_000;

    private record Anchor(int id, int width, int height) {}

    private record Blip(byte[] data, String kind) {}

    /** An OfficeArt record: where its body starts and how long it is. */
    private record Art(int type, int instance, int start, int length) {}

    private final DocFile file;
    private final List<String> warnings;
    private Map<Integer, Integer> pibs;
    private List<Integer> store;
    private final List<Map<Integer, Anchor>> anchors = Arrays.asList(null, null);
    private final Map<Integer, String> inline = new HashMap<>();
    private final Map<Integer, String> floating = new HashMap<>();
    private long decoded;
    private int shape = -1;
    private int visited;

    DocPictures(DocFile file, List<String> warnings) {
        this.file = file;
        this.warnings = warnings;
    }

    /**
     * The picture of an in-line picture character, from its PICF at {@code fc} in the Data stream. A picture is decoded
     * once, however often the text shows it.
     */
    String inline(int fc) {
        String pict = inline.get(fc);
        if (pict == null) {
            pict = readInline(fc);
            inline.put(fc, pict);
        }
        return pict;
    }

    private String readInline(int fc) {
        byte[] data = file.data;
        if (data == null || fc < 0 || fc > data.length - 68) {
            warn("DOC: a picture whose data is missing is left out.");
            return "";
        }
        int end = (int) Math.min(fc + (DocFile.i32(data, fc) & 0xFFFFFFFFL), data.length);
        int mode = DocFile.u16(data, fc + 6);
        int width = Sprms.signed(data, fc + 28) * DocFile.u16(data, fc + 32) / 1000;
        int height = Sprms.signed(data, fc + 30) * DocFile.u16(data, fc + 34) / 1000;
        int at = fc + DocFile.u16(data, fc + 4);
        if (mode == 0x66 && at < end) {
            at += 1 + (data[at] & 0xFF);
        }
        if (mode != 0x64 && mode != 0x66) {
            warn("DOC: a picture in an old metafile form is left out.");
            return "";
        }

        // An OfficeArtInlineSpContainer: the shape, then the BLIP store entries it uses.
        for (Art art : records(data, at, end)) {
            Blip blip = art.type() == 0xF007 ? blip(data, art.start(), art.start() + art.length())
                    : art.type() >= 0xF018 && art.type() <= 0xF117 ? picture(data, art) : null;
            if (blip != null) {
                return pict(blip, width, height);
            }
        }
        warn("DOC: a picture in a form that cannot be read is left out.");
        return "";
    }

    /** The picture of a floating shape anchored at {@code cp} (PlcSpa), read in line. */
    String floating(int cp) {
        String known = floating.get(cp);
        if (known != null) {
            return known;
        }

        // Shapes of the headers have their own list, counted from the start of the header story.
        boolean header = cp >= file.storyStart(2) && cp < file.storyStart(3);
        Anchor anchor = anchors(header ? 1 : 0).get(header ? cp - file.storyStart(2) : cp);
        String pict = "";
        if (anchor != null) {
            readDrawings();
            Integer pib = pibs.get(anchor.id());
            Blip blip = pib != null && pib > 0 && pib <= store.size() ? storeEntry(store.get(pib - 1)) : null;
            if (blip != null) {
                warn("DOC: a floating picture is read in line.");
                pict = pict(blip, Math.absExact(anchor.width()), Math.absExact(anchor.height()));
            }
        }
        if (pict.isEmpty()) {
            warn("DOC: a drawing, text box or shape other than a picture is left out.");
        }
        floating.put(cp, pict);
        return pict;
    }

    /** The shapes anchored in the main text (0) or the headers (1), by their CP: shape id and size (FSPA). */
    private Map<Integer, Anchor> anchors(int kind) {
        Map<Integer, Anchor> known = anchors.get(kind);
        if (known != null) {
            return known;
        }
        Map<Integer, Anchor> read = new HashMap<>();
        byte[] spa = file.tableSlice(kind == 1 ? DocFile.PLC_SPA_HDR : DocFile.PLC_SPA_MOM);
        int count = spa.length >= 4 ? (spa.length - 4) / 30 : 0;
        for (int index = 0; index < count; index++) {
            int entry = (count + 1) * 4 + index * 26;
            read.putIfAbsent(DocFile.i32(spa, index * 4), new Anchor(DocFile.i32(spa, entry), DocFile.i32(spa, entry + 12) - DocFile.i32(spa, entry + 4),
                    DocFile.i32(spa, entry + 16) - DocFile.i32(spa, entry + 8)));
        }
        anchors.set(kind, read);
        return read;
    }

    /** The drawing group (OfficeArtContent): the BLIP store's entries and each shape's BLIP. */
    private void readDrawings() {
        if (pibs != null) {
            return;
        }
        pibs = new HashMap<>();
        store = new ArrayList<>();
        int length = file.tableSlice(DocFile.DGG_INFO).length;
        if (length > 0) {
            int at = file.tableOffset(DocFile.DGG_INFO);
            walk(at, at + length, 0);
        }
    }

    private void walk(int from, int to, int depth) {
        for (Art art : records(file.table, from, to)) {
            if (++visited > MAX_RECORDS || depth > 16) {
                return;
            }
            int start = art.start();
            int length = art.length();
            switch (art.type()) {
                case 0xF001 -> records(file.table, start, start + length).forEach(entry -> store.add(entry.start() - 8));
                case 0xF000, 0xF002, 0xF003, 0xF004 -> walk(start, start + length, depth + 1);
                case 0xF00A -> {
                    if (length >= 8) {
                        shape = DocFile.i32(file.table, start);
                    }
                }
                case 0xF00B -> {
                    // The shape's properties: pib (0x4104) names its BLIP in the store.
                    for (int property = 0; shape != -1 && property * 6 + 6 <= length; property++) {
                        if ((DocFile.u16(file.table, start + property * 6) & 0x3FFF) == 0x0104) {
                            pibs.putIfAbsent(shape, DocFile.i32(file.table, start + property * 6 + 2));
                            break;
                        }
                    }
                }
                default -> { }
            }
        }
    }

    /** The picture of an entry of the drawing group's store, its record header first. */
    private Blip storeEntry(int at) {
        byte[] table = file.table;
        if (at < 0 || at > table.length - 8 || DocFile.u16(table, at + 2) != 0xF007) {
            return null;
        }
        return blip(table, at + 8, (int) Math.min(at + 8 + (DocFile.i32(table, at + 4) & 0xFFFFFFFFL), table.length));
    }

    /** The picture of a BLIP store entry (FBSE) at {@code at}: its BLIP follows it, or is in the document stream at foDelay. */
    private Blip blip(byte[] source, int at, int end) {
        if (at < 0 || at + 36 > end) {
            return null;
        }
        int size = DocFile.i32(source, at + 20);
        int offset = DocFile.i32(source, at + 28);
        int blip = at + 36 + (source[at + 33] & 0xFF);
        if (blip + 8 <= end) {
            return picture(source, records(source, blip, end).iterator().next());
        }

        // The BLIP is stored in the document stream (a delayed entry).
        if (size > 8 && offset >= 0 && (long) offset + size <= file.word.length) {
            return picture(file.word, records(file.word, offset, offset + size).iterator().next());
        }
        return null;
    }

    /** A BLIP record's picture: its unique ids skipped, a metafile inflated. */
    private Blip picture(byte[] source, Art art) {
        int at = art.start() + ((art.instance() & 1) == 1 ? 32 : 16);
        int end = art.start() + art.length();
        switch (art.type()) {
            case 0xF01A, 0xF01B -> {
                if (at + 34 > end) {
                    return null;
                }
                int size = DocFile.i32(source, at);
                int saved = DocFile.i32(source, at + 28);
                boolean compressed = source[at + 32] == 0;
                at += 34;
                if (saved < 0 || (long) at + saved > end || size < 0 || size > ReaderGuard.MAX_DECODED_BYTES) {
                    return null;
                }
                charge(compressed ? size : saved);
                byte[] metafile = compressed ? inflate(source, at, saved, size) : Arrays.copyOfRange(source, at, at + saved);
                return metafile == null ? null : new Blip(metafile, art.type() == 0xF01A ? "\\emfblip" : "\\wmetafile8");
            }
            case 0xF01D, 0xF02A, 0xF01E, 0xF01F, 0xF029 -> {
                at++;
                if (at > end) {
                    return null;
                }
                charge(end - at);
                byte[] bytes = Arrays.copyOfRange(source, at, end);
                if (art.type() == 0xF01D || art.type() == 0xF02A) {
                    return new Blip(bytes, "\\jpegblip");
                }
                if (art.type() == 0xF01F) {
                    bytes = bitmap(bytes);
                }
                if (art.type() != 0xF01E) {
                    try {
                        bytes = ImageConversion.toPng(bytes);
                    } catch (DocumentValidationException | UnsupportedFeatureException | ImageException exception) {
                        return null;
                    }
                }
                return new Blip(bytes, "\\pngblip");
            }
            default -> {
                return null;
            }
        }
    }

    /** A DIB: a bitmap file once its 14-byte file header is in front. */
    private static byte[] bitmap(byte[] dib) {
        int colors = dib.length >= 36 ? DocFile.i32(dib, 32) : 0;
        int bits = dib.length >= 16 ? DocFile.u16(dib, 14) : 24;
        int palette = colors > 0 ? colors : bits <= 8 ? 1 << bits : 0;
        return ByteBuffer.allocate(14 + dib.length).order(ByteOrder.LITTLE_ENDIAN).put((byte) 'B').put((byte) 'M').putInt(14 + dib.length).putInt(0)
                .putInt(14 + (dib.length >= 4 ? DocFile.i32(dib, 0) : 40) + palette * 4).put(dib).array();
    }

    /** Counts the bytes a picture decodes to: all pictures of a document together stay within the decoded-size limit. */
    private void charge(long bytes) {
        decoded += bytes;
        if (decoded > ReaderGuard.MAX_DECODED_BYTES) {
            throw new DocumentValidationException("DOC: the pictures are larger than the decoded-size limit.");
        }
    }

    /** The inflated bytes, at most {@code size} (fewer when the data ends early); null for damaged data. */
    private static byte[] inflate(byte[] source, int at, int length, int size) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(source, at, length);
            byte[] output = new byte[size];
            int read = 0;
            while (read < size) {
                int count = inflater.inflate(output, read, size - read);
                if (count == 0) {
                    break;
                }
                read += count;
            }
            return read == size ? output : Arrays.copyOf(output, read);
        } catch (DataFormatException damaged) {
            return null;
        } finally {
            inflater.end();
        }
    }

    /** The OfficeArt records between two offsets, read as they are asked for. */
    private static Iterable<Art> records(byte[] source, int from, int to) {
        int end = Math.min(to, source.length);
        return () -> new Iterator<>() {
            private int at = from;
            private int count;

            @Override
            public boolean hasNext() {
                return at >= 0 && at <= end - 8 && count < MAX_RECORDS;
            }

            @Override
            public Art next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                count++;
                int start = at + 8;
                int length = (int) Math.min(DocFile.i32(source, at + 4) & 0xFFFFFFFFL, end - start);
                Art art = new Art(DocFile.u16(source, at + 2), DocFile.u16(source, at) >> 4, start, length);
                at = start + length;
                return art;
            }
        };
    }

    private static String pict(Blip picture, int width, int height) {
        StringBuilder rtf = new StringBuilder(picture.data().length * 2 + 64).append("{\\pict").append(picture.kind());
        if (width > 0 && height > 0) {
            rtf.append("\\picwgoal").append(width).append("\\pichgoal").append(height);
        }
        return rtf.append('\n').append(HexFormat.of().withUpperCase().formatHex(picture.data())).append('}').toString();
    }

    private void warn(String message) {
        if (!warnings.contains(message)) {
            warnings.add(message);
        }
    }
}
