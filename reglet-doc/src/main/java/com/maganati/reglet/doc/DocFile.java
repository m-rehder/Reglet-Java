package com.maganati.reglet.doc;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.Charsets;
import com.maganati.reglet.internal.CompoundFile;
import com.maganati.reglet.internal.ReaderGuard;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The parts of a Word 97–2003 binary file (MS-DOC) the reader uses: the streams, the FIB's counts and table positions,
 * the piece table with the document's text, and the character and paragraph property pages (FKPs).
 * Every offset and count comes from the file and is checked against the stream it points into.
 */
final class DocFile {
    // The FIB's table entries the reader uses (indices into FibRgFcLcb97).
    static final int STSHF = 1;
    static final int PLCFFND_REF = 2;
    static final int PLCFFND_TXT = 3;
    static final int PLCFAND_REF = 4;
    static final int PLCFAND_TXT = 5;
    static final int PLCF_SED = 6;
    static final int PLCF_HDD = 11;
    static final int PLCF_BTE_CHPX = 12;
    static final int PLCF_BTE_PAPX = 13;
    static final int STTBF_FFN = 15;
    static final int STTBF_BKMK = 21;
    static final int PLCF_BKF = 22;
    static final int PLCF_BKL = 23;
    static final int DOP = 31;
    static final int CLX = 33;
    static final int GRP_XST_ATN_OWNERS = 36;
    static final int STTBF_ATN_BKMK = 37;
    static final int PLC_SPA_MOM = 40;
    static final int PLC_SPA_HDR = 41;
    static final int PLCF_ATN_BKF = 42;
    static final int PLCF_ATN_BKL = 43;
    static final int PLCFEND_REF = 46;
    static final int PLCFEND_TXT = 47;
    static final int DGG_INFO = 50;
    static final int STTBF_RMARK = 51;
    static final int PLF_LST = 73;
    static final int PLF_LFO = 74;

    static final byte[] NONE = new byte[0];

    /** The isprm of a Prm0 (a piece's single property) to its sprm; 0 where none (MS-DOC 2.2.5.1). */
    private static final int[] PRM_SPRMS = {
        0x0000, 0x0000, 0x0000, 0x0000, 0x2402, 0x2403, 0x0000, 0x2405, 0x2406, 0x2407, 0x0000, 0x0000, 0x260A, 0x0000, 0x240C, 0x0000,
        0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x2416, 0x2417, 0x0000, 0x0000, 0x0000, 0x261B, 0x0000, 0x0000,
        0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x2423, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x242A, 0x0000, 0x0000, 0x0000,
        0x0000, 0x0000, 0x2430, 0x2431, 0x0000, 0x2433, 0x2434, 0x2435, 0x2436, 0x2437, 0x2438, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000,
        0x0000, 0x0800, 0x0801, 0x0802, 0x0000, 0x0000, 0x0000, 0x0806, 0x0000, 0x0000, 0x0000, 0x080A, 0x0000, 0x2A0C, 0x0858, 0x2859,
        0x0000, 0x0000, 0x0000, 0x2A33, 0x0000, 0x0835, 0x0836, 0x0837, 0x0838, 0x0839, 0x083A, 0x083B, 0x083C, 0x0000, 0x2A3E, 0x0000,
        0x0000, 0x0000, 0x2A42, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x2A48, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000,
        0x0000, 0x0000, 0x0000, 0x2A53, 0x0854, 0x0855, 0x0856, 0x0000, 0x2640, 0x2441, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000, 0x0000,
    };

    private record Piece(int fc, boolean compressed, int prm) {}

    /** A character run with the grpprl of its CHPX and of its piece. */
    record CharacterRun(int start, int end, byte[] chpx, byte[] piece) {}

    /** The style and grpprl of a paragraph. */
    record Papx(int istd, byte[] grpprl) {}

    private record ChpxEnd(byte[] grpprl, int end) {}

    private static final ChpxEnd NO_CHPX = new ChpxEnd(NONE, -1);
    private static final Papx NO_PAPX = new Papx(0, NONE);

    /** The WordDocument stream: the FIB, the text and the property pages. */
    final byte[] word;
    /** The table stream (0Table or 1Table): styles, fonts, PLCs and the piece table. */
    final byte[] table;
    /** The Data stream: pictures and large paragraph properties; null when the file has none. */
    final byte[] data;
    /** The summary information property set (title, author and the like); null when the file has none. */
    final byte[] summary;
    /** The character counts of the stories: main text, footnotes, headers, macros, comments, endnotes, text boxes, header text boxes. */
    final int[] ccp;
    /** The text of every story, one character a CP. */
    final String text;

    private final int[] fcLcb;
    private int[] pieceCps;
    private Piece[] pieces;
    private final List<byte[]> prcs = new ArrayList<>();
    private final Map<Integer, byte[]> pages = new HashMap<>();

    private DocFile(byte[] word, byte[] table, byte[] data, byte[] summary, int[] ccp, int[] fcLcb) {
        this.word = word;
        this.table = table;
        this.data = data;
        this.summary = summary;
        this.ccp = ccp;
        this.fcLcb = fcLcb;
        readPieceTable();
        text = readText();
    }

    /** Whether odd and even pages have their own headers (the DOP's fFacingPages). */
    boolean facingPages() {
        byte[] dop = tableSlice(DOP);
        return dop.length > 0 && (dop[0] & 0x01) != 0;
    }

    /** The first CP of a story: 0 main text, 1 footnotes, 2 headers, 4 comments, 5 endnotes. */
    int storyStart(int story) {
        int start = 0;
        for (int index = 0; index < story; index++) {
            start = Math.addExact(start, ccp[index]);
        }
        return start;
    }

    /** Reads the streams of a DOC file and refuses what is not a Word 97–2003 document the reader can read. */
    static DocFile load(byte[] bytes) {
        byte[] word = CompoundFile.read(bytes, "WordDocument");
        if (word == null) {
            throw new DocumentValidationException("DOC: the file has no WordDocument stream.");
        }
        if (word.length < 154 || u16(word, 0) != 0xA5EC) {
            throw new DocumentValidationException("DOC: the file is not a Word 97–2003 document.");
        }
        if (u16(word, 2) < 0x00C0) {
            throw new DocumentValidationException("DOC: Word 6.0 and Word 95 documents are not read; save them as a newer format.");
        }
        int flags = u16(word, 10);
        if ((flags & 0x0100) != 0) {
            throw new DocumentValidationException("DOC: the document is encrypted; encrypted DOC files are not read.");
        }
        byte[] table = CompoundFile.read(bytes, (flags & 0x0200) != 0 ? "1Table" : "0Table");
        if (table == null) {
            throw new DocumentValidationException("DOC: the file has no table stream.");
        }

        // FibBase, then the counted arrays: FibRgW97, FibRgLw97 (the CP counts) and FibRgFcLcb (the table positions).
        int at = 32;
        at += 2 + u16(word, at) * 2;
        int cslw = u16(word, at);
        if (cslw < 11 || at + 2 + cslw * 4 + 2 > word.length) {
            throw new DocumentValidationException("DOC: the file information block is truncated.");
        }
        int[] ccp = new int[8];
        for (int index = 0; index < 8; index++) {
            ccp[index] = Math.max(0, i32(word, at + 2 + (3 + index) * 4));
        }
        at += 2 + cslw * 4;
        int pairs = u16(word, at);
        at += 2;
        int[] fcLcb = new int[Math.min(pairs, (word.length - at) / 8) * 2];
        for (int index = 0; index < fcLcb.length; index++) {
            fcLcb[index] = i32(word, at + index * 4);
        }
        return new DocFile(word, table, CompoundFile.read(bytes, "Data"), CompoundFile.read(bytes, "\u0005SummaryInformation"), ccp, fcLcb);
    }

    /** The bytes of a FIB table entry in the table stream; empty when the file has none. */
    byte[] tableSlice(int entry) {
        if (entry * 2 + 1 >= fcLcb.length) {
            return NONE;
        }
        int fc = fcLcb[entry * 2];
        int lcb = fcLcb[entry * 2 + 1];
        if (lcb <= 0) {
            return NONE;
        }
        if (fc < 0 || (long) fc + lcb > table.length) {
            throw new DocumentValidationException("DOC: a table of the file lies outside its table stream.");
        }
        return Arrays.copyOfRange(table, fc, fc + lcb);
    }

    /** The offset of a FIB table entry in the table stream, for tables whose length the FIB does not give. */
    int tableOffset(int entry) {
        return entry * 2 + 1 < fcLcb.length ? fcLcb[entry * 2] : 0;
    }

    /** The grpprl of a piece's properties (its Prm): a Prc's sprms, or the single sprm of a Prm0. */
    byte[] pieceSprms(int cp) {
        int index = pieceAt(cp);
        if (index < 0) {
            return NONE;
        }
        int prm = pieces[index].prm();
        if ((prm & 1) != 0) {
            int igrpprl = prm >> 1;
            return igrpprl < prcs.size() ? prcs.get(igrpprl) : NONE;
        }
        int sprm = PRM_SPRMS[prm >> 1 & 0x7F];
        return sprm == 0 ? NONE : new byte[] {(byte) sprm, (byte) (sprm >> 8), (byte) (prm >> 8)};
    }

    /** The stream offset of the character at a CP. */
    private int fcOf(int cp) {
        int index = pieceAt(cp);
        if (index < 0) {
            return -1;
        }
        Piece piece = pieces[index];
        return piece.fc() + (cp - pieceCps[index]) * (piece.compressed() ? 1 : 2);
    }

    /** The character runs of a CP range. */
    List<CharacterRun> characterRuns(int start, int end) {
        List<CharacterRun> runs = new ArrayList<>();
        int cp = start;
        while (cp < end) {
            int index = pieceAt(cp);
            if (index < 0) {
                break;
            }
            Piece piece = pieces[index];
            int pieceEnd = Math.min(end, pieceCps[index + 1]);
            int width = piece.compressed() ? 1 : 2;
            byte[] prm = pieceSprms(cp);
            while (cp < pieceEnd) {
                int fc = piece.fc() + (cp - pieceCps[index]) * width;
                ChpxEnd chpx = chpxAt(fc);
                int next = chpx.end() > fc ? Math.min(pieceEnd, pieceCps[index] + (int) Math.min(((long) chpx.end() - piece.fc() + width - 1) / width, Integer.MAX_VALUE)) : pieceEnd;
                next = Math.max(next, cp + 1);
                runs.add(new CharacterRun(cp, next, chpx.grpprl(), prm));
                cp = next;
            }
        }
        return runs;
    }

    /** The style and grpprl of the paragraph whose mark is at a CP, its piece's sprms added. */
    Papx paragraph(int markCp) {
        int fc = fcOf(markCp);
        Papx papx = fc < 0 ? NO_PAPX : papxAt(fc);
        byte[] grpprl = huge(papx.grpprl());
        byte[] prm = pieceSprms(markCp);
        if (prm.length > 0) {
            int length = grpprl.length;
            grpprl = Arrays.copyOf(grpprl, length + prm.length);
            System.arraycopy(prm, 0, grpprl, length, prm.length);
        }
        return new Papx(papx.istd(), grpprl);
    }

    /** sprmPHugePapx, alone in a PAPX that did not fit its page: the real grpprl is in the Data stream at its offset. */
    private byte[] huge(byte[] papx) {
        if (papx.length < 6 || u16(papx, 0) != 0x6646) {
            return papx;
        }
        int fc = i32(papx, 2);
        if (data == null || fc < 0 || fc + 2L > data.length) {
            return NONE;
        }
        int size = u16(data, fc);
        return fc + 2 + size <= data.length ? Arrays.copyOfRange(data, fc + 2, fc + 2 + size) : NONE;
    }

    private ChpxEnd chpxAt(int fc) {
        byte[] page = fkpPage(PLCF_BTE_CHPX, fc);
        if (page == null) {
            return NO_CHPX;
        }
        int count = page[511] & 0xFF;
        for (int run = 0; run < count; run++) {
            int to = i32(page, (run + 1) * 4);
            if (fc < i32(page, run * 4) || fc >= to) {
                continue;
            }
            if ((count + 1) * 4 + run >= 511) {
                return NO_CHPX;
            }
            int offset = (page[(count + 1) * 4 + run] & 0xFF) * 2;
            if (offset == 0 || offset >= 511) {
                return new ChpxEnd(NONE, to);
            }
            int length = Math.min(page[offset] & 0xFF, 511 - offset - 1);
            return new ChpxEnd(Arrays.copyOfRange(page, offset + 1, offset + 1 + length), to);
        }
        return NO_CHPX;
    }

    private Papx papxAt(int fc) {
        byte[] page = fkpPage(PLCF_BTE_PAPX, fc);
        if (page == null) {
            return NO_PAPX;
        }
        int count = page[511] & 0xFF;
        for (int run = 0; run < count; run++) {
            if (fc < i32(page, run * 4) || fc >= i32(page, (run + 1) * 4)) {
                continue;
            }

            // A page has room for at most 29 paragraphs; a larger count points past it.
            if ((count + 1) * 4 + run * 13 >= 511) {
                return NO_PAPX;
            }
            int offset = (page[(count + 1) * 4 + run * 13] & 0xFF) * 2;
            if (offset == 0 || offset >= 510) {
                return NO_PAPX;
            }

            // PapxInFkp: a count of words, or 0 and the count in the next byte (MS-DOC 2.9.175).
            int cb = page[offset] & 0xFF;
            int start = cb != 0 ? offset + 1 : offset + 2;
            int length = Math.min(cb != 0 ? cb * 2 - 1 : (page[offset + 1] & 0xFF) * 2, 511 - start);
            return length < 2 ? NO_PAPX : new Papx(u16(page, start), Arrays.copyOfRange(page, start + 2, start + length));
        }
        return NO_PAPX;
    }

    /** The FKP page a bin table (PlcBteChpx or PlcBtePapx) gives for a stream offset. */
    private byte[] fkpPage(int entry, int fc) {
        // Read in place: the bin table is asked once a run, a copy each time would make that quadratic.
        if (entry * 2 + 1 >= fcLcb.length) {
            return null;
        }
        int base = fcLcb[entry * 2];
        int size = fcLcb[entry * 2 + 1];
        if (size <= 0) {
            return null;
        }
        if (base < 0 || (long) base + size > table.length) {
            throw new DocumentValidationException("DOC: a table of the file lies outside its table stream.");
        }
        int count = (size - 4) / 8;
        if (count <= 0 || fc < i32(table, base)) {
            return null;
        }
        int low = 0;
        int high = count - 1;
        while (low < high) {
            int middle = (low + high + 1) / 2;
            if (i32(table, base + middle * 4) <= fc) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        int pn = i32(table, base + (count + 1) * 4 + low * 4) & 0x3FFFFF;
        byte[] page = pages.get(pn);
        if (page == null) {
            if ((pn + 1) * 512L > word.length) {
                throw new DocumentValidationException("DOC: a property page lies outside the document stream.");
            }
            page = Arrays.copyOfRange(word, pn * 512, pn * 512 + 512);
            if ((page[511] & 0xFF) > 101) {
                throw new DocumentValidationException("DOC: a property page holds more runs than fit.");
            }
            pages.put(pn, page);
        }
        return page;
    }

    private int pieceAt(int cp) {
        int index = Arrays.binarySearch(pieceCps, cp);
        index = index >= 0 ? index : ~index - 1;
        return index >= 0 && index < pieces.length ? index : -1;
    }

    private void readPieceTable() {
        // The Clx: property groups (Prc, 0x01) and then the piece table (Pcdt, 0x02).
        byte[] clx = tableSlice(CLX);
        int at = 0;
        while (at < clx.length && clx[at] == 0x01) {
            int size = (short) u16(clx, at + 1);
            if (size < 0 || at + 3 + size > clx.length) {
                throw new DocumentValidationException("DOC: the piece table's properties are truncated.");
            }
            prcs.add(Arrays.copyOfRange(clx, at + 3, at + 3 + size));
            at += 3 + size;
        }
        if (at + 5 > clx.length || clx[at] != 0x02) {
            throw new DocumentValidationException("DOC: the file has no piece table.");
        }
        int length = i32(clx, at + 1);
        if (length < 4 || (long) at + 5 + length > clx.length || (length - 4) % 12 != 0) {
            throw new DocumentValidationException("DOC: the piece table is truncated.");
        }
        int plc = at + 5;
        int count = (length - 4) / 12;
        pieceCps = new int[count + 1];
        for (int index = 0; index <= count; index++) {
            pieceCps[index] = i32(clx, plc + index * 4);
            if (pieceCps[index] < 0 || (index > 0 && pieceCps[index] < pieceCps[index - 1])) {
                throw new DocumentValidationException("DOC: the piece table's positions are out of order.");
            }
        }
        if (pieceCps[count] > ReaderGuard.maxTextLength()) {
            throw new DocumentValidationException("DOC: the document has more than " + ReaderGuard.maxTextLength() + " characters.");
        }
        pieces = new Piece[count];
        for (int index = 0; index < count; index++) {
            int descriptor = plc + (count + 1) * 4 + index * 8;
            int fc = i32(clx, descriptor + 2);
            boolean compressed = (fc & 0x40000000) != 0;
            int offset = fc & 0x3FFFFFFF;
            pieces[index] = new Piece(compressed ? offset / 2 : offset, compressed, u16(clx, descriptor + 6));
        }
    }

    private String readText() {
        StringBuilder result = new StringBuilder(pieceCps[pieceCps.length - 1]);
        for (int index = 0; index < pieces.length; index++) {
            Piece piece = pieces[index];
            int count = pieceCps[index + 1] - pieceCps[index];
            if (piece.fc() + (long) count * (piece.compressed() ? 1 : 2) > word.length) {
                throw new DocumentValidationException("DOC: a piece of text lies outside the document stream.");
            }
            result.append(piece.compressed() ? latin(word, piece.fc(), count) : utf16(word, piece.fc(), count));
        }
        return result.toString();
    }

    /** Single-byte text in Windows-1252. */
    static String latin(byte[] data, int offset, int count) {
        return Charsets.decode(1252, Arrays.copyOfRange(data, offset, offset + count));
    }

    /** UTF-16 text: always one character for two bytes (CPs count them), half a surrogate pair becoming U+FFFD. Java's decoder may merge two. */
    static String utf16(byte[] data, int offset, int count) {
        char[] characters = new char[count];
        for (int index = 0; index < count; index++) {
            characters[index] = (char) u16(data, offset + index * 2);
        }
        for (int index = 0; index < count; index++) {
            if (Character.isHighSurrogate(characters[index]) && index + 1 < count && Character.isLowSurrogate(characters[index + 1])) {
                index++;
            } else if (Character.isSurrogate(characters[index])) {
                characters[index] = '\uFFFD';
            }
        }
        return new String(characters);
    }

    static int u16(byte[] data, int offset) {
        if (offset < 0 || offset > data.length - 2) {
            throw new DocumentValidationException("DOC: a structure is truncated.");
        }
        return data[offset] & 0xFF | (data[offset + 1] & 0xFF) << 8;
    }

    static int i32(byte[] data, int offset) {
        if (offset < 0 || offset > data.length - 4) {
            throw new DocumentValidationException("DOC: a structure is truncated.");
        }
        return u16(data, offset) | u16(data, offset + 2) << 16;
    }
}
