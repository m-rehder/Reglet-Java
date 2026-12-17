package com.maganati.reglet.doc;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ReaderGuard;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;

/**
 * Translates a DOC file into the RTF Word itself would write for it (ADR-0053 phase 9): the same properties under their
 * RTF names, so that the RTF reader maps them to the model as it maps Word's RTF. Paragraphs and runs carry their
 * properties fully resolved (style, character style and direct formatting), as Word's RTF does.
 */
final class DocRtf {
    private static final String[] BAND_WORDS = {"\\headerl", "\\header", "\\footerl", "\\footer", "\\headerf", "\\footerf"};

    private record Range(int start, int end) {}

    private record Note(int kind, int index) {}

    private record CommentText(Range text, String initials, String author, String range) {}

    private record SectionEnd(int end, Sep sep) {}

    private record Formats(Pap pap, Chp chp, byte[] grpprl) {}

    private final DocFile file;
    private final DocStyles styles;
    private final DocPictures pictures;
    private final StringBuilder rtf = new StringBuilder();
    private final List<Integer> colors = new ArrayList<>();
    private final Map<Integer, Integer> colorIndex = new HashMap<>();
    private final ToIntFunction<Integer> color = this::color;
    private final Map<Integer, Note> notes = new HashMap<>();
    private final List<List<Range>> noteTexts = List.of(new ArrayList<>(), new ArrayList<>());
    private final Map<Integer, Integer> comments = new HashMap<>();
    private final List<CommentText> commentTexts = new ArrayList<>();
    private final Map<Integer, List<String>> marksBefore = new HashMap<>();
    private final Map<Integer, Formats> paragraphs = new HashMap<>();
    private final Set<Integer> sectionEnds = new HashSet<>();

    /** The open fields: whether each is still in its instruction. */
    private final Deque<Boolean> fields = new ArrayDeque<>();

    /** The properties of the open run; null when none is open. */
    private String group;
    private int rowIndex = -1;
    private boolean inRow;
    private boolean inStory;

    // The last scan for a row's end: table paragraphs without one would otherwise each scan to the end again.
    private int scanFrom = -1;
    private int scanEnd = -1;
    private int scanFound = -1;

    private DocRtf(DocFile file, List<String> warnings) {
        this.file = file;
        styles = new DocStyles(file);
        pictures = new DocPictures(file, warnings);
    }

    /** The RTF of a DOC file; the warnings get what it leaves out. */
    static byte[] translate(DocFile file, List<String> warnings) {
        return new DocRtf(file, warnings).write();
    }

    private byte[] write() {
        readNotes();
        readComments();
        readBookmarks();
        List<SectionEnd> sections = readSections();
        List<Range> headers = readHeaders();
        int start = 0;
        for (int index = 0; index < sections.size(); index++) {
            SectionEnd section = sections.get(index);
            if (index > 0) {
                rtf.append("\\sect");
            }
            rtf.append("\\sectd").append(sectionRtf(section.sep()));
            writeHeaders(headers, index, section.sep());
            rtf.append('\n');
            writeRange(start, Math.min(section.end(), file.ccp[0]));
            start = section.end();
        }
        closeFields(0);

        StringBuilder head = new StringBuilder("{\\rtf1\\ansi\\ansicpg1252\\deff0\\uc0");
        if (file.facingPages()) {
            head.append("\\facingp");
        }
        head.append(fonts()).append("{\\colortbl;");
        for (int value : colors) {
            head.append("\\red").append(value >> 16).append("\\green").append(value >> 8 & 0xFF).append("\\blue").append(value & 0xFF).append(';');
        }
        head.append('}').append(styleSheet()).append(DocLists.writeRtf(file)).append(revisionTable()).append(DocMetadata.infoRtf(file)).append('\n');
        return rtf.insert(0, head).append('}').toString().getBytes(StandardCharsets.US_ASCII);
    }

    /** Writes the paragraphs of a CP range: a section of the main text, a note, a comment or a header. */
    private void writeRange(int start, int limit) {
        // The FIB's counts may claim more text than the piece table holds.
        int end = Math.min(limit, file.text.length());
        int cp = Math.max(start, 0);
        while (cp < end) {
            Cancellation.check();
            checkSize();
            int mark = nextMark(cp, end);
            Formats formats = mark < end ? paragraphAt(mark) : new Formats(new Pap(), styles.paragraph(0).chp(), DocFile.NONE);
            Pap pap = formats.pap();
            int depth = pap.inTable ? Math.max(pap.depth, 1) : 0;
            if (depth >= 1 && !inRow) {
                startRow(mark, end);
            } else if (depth == 0) {
                rowIndex = -1;
                inRow = false;
            }

            // As the DOCX reader does: an empty paragraph that only ends a section is no paragraph, and one that only
            // holds a page break is the break.
            if (depth == 0 && mark < end && !marksBefore.containsKey(mark) && !marksBefore.containsKey(cp) && file.text.charAt(cp) == '\f'
                    && (mark == cp || (mark == cp + 1 && file.text.charAt(mark) == '\r'))) {
                rtf.append(mark == cp ? "" : "\\pard\\plain\\page\n");
                cp = mark + 1;
                continue;
            }
            rtf.append("\\pard\\plain");
            paragraphRtf(pap, depth);
            writeRuns(cp, mark, formats.chp());
            closeGroup();
            if (mark >= end) {
                rtf.append("\\par\n");
                break;
            }
            writeMarksAt(mark);
            closeGroup();
            char character = file.text.charAt(mark);
            if (character == '\u0007' && depth <= 1) {
                rtf.append(pap.rowEnd ? "\\row" : "\\cell");
                inRow &= !pap.rowEnd;
            } else if (depth >= 2 && pap.innerRowEnd) {
                rtf.append("{\\*\\nesttableprops ").append(new Tap(formats.grpprl()).writeRtf(false, false, color)).append("\\nestrow}{\\nonesttables\\par}");
            } else {
                rtf.append(depth >= 2 && (pap.innerCell || character == '\u0007') ? "\\nestcell" : "\\par");
            }
            rtf.append('\n');
            cp = mark + 1;
        }
    }

    /** The next paragraph mark at or after {@code from}, or {@code end}. */
    private int nextMark(int from, int end) {
        int mark = from;
        while (mark < end && !isMark(mark)) {
            mark++;
        }
        return mark;
    }

    /** A row of the outermost table starts: its definition comes from the row's end mark further on. */
    private void startRow(int from, int end) {
        inRow = true;
        int rowEnd = rowEnd(from, end);
        if (rowEnd >= end) {
            // A row without its end mark: its cells are read as paragraphs.
            rowIndex = 0;
            return;
        }

        // The last row of a table takes the table's bottom border: no row of the same table follows its end.
        int next = nextMark(rowEnd + 1, end);
        Pap following = next < end ? paragraphAt(next).pap() : null;
        boolean last = following == null || !following.inTable || Math.max(following.depth, 1) != 1;
        rowIndex++;
        rtf.append(new Tap(paragraphAt(rowEnd).grpprl()).writeRtf(rowIndex == 0, last, color)).append('\n');
    }

    /** The mark that ends the outermost table row at or after {@code from}, or {@code end}. */
    private int rowEnd(int from, int end) {
        if (scanEnd == end && from >= scanFrom && from <= scanFound) {
            return scanFound;
        }
        int found = end;
        for (int mark = from; mark < end; mark++) {
            if (isMark(mark)) {
                Pap pap = paragraphAt(mark).pap();
                if (pap.inTable && pap.rowEnd && Math.max(pap.depth, 1) == 1) {
                    found = mark;
                    break;
                }
            }
        }
        scanFrom = from;
        scanEnd = end;
        scanFound = found;
        return found;
    }

    private void checkSize() {
        if (rtf.length() > ReaderGuard.MAX_DECODED_BYTES) {
            throw new DocumentValidationException("DOC: the document is too large to read.");
        }
    }

    /** Closes the fields still open above {@code depth}: a story's fields end with the story. */
    private void closeFields(int depth) {
        while (fields.size() > depth) {
            closeField();
        }
    }

    private void closeField() {
        closeGroup();
        rtf.append(fields.pop() ? "}{\\fldrslt }}" : "}}");
    }

    private boolean isMark(int cp) {
        char character = file.text.charAt(cp);
        return character == '\r' || character == '\u0007' || (character == '\f' && sectionEnds.contains(cp + 1));
    }

    private Formats paragraphAt(int mark) {
        Formats known = paragraphs.get(mark);
        if (known != null) {
            return known;
        }
        DocFile.Papx papx = file.paragraph(mark);
        DocStyles.Formats style = styles.paragraph(papx.istd());
        Pap pap = style.pap().copy();
        pap.apply(papx.grpprl());
        pap.style = styles.isParagraph(papx.istd()) ? papx.istd() : 0;
        Formats formats = new Formats(pap, style.chp(), papx.grpprl());
        paragraphs.put(mark, formats);
        return formats;
    }

    private void writeRuns(int start, int end, Chp paragraph) {
        if (start >= end) {
            writeMarksAt(start);
            return;
        }
        IntFunction<Chp> characterStyle = istd -> styles.character(istd, paragraph);
        for (DocFile.CharacterRun run : file.characterRuns(start, end)) {
            Chp chp = paragraph.copy();
            chp.apply(run.chpx(), paragraph, characterStyle);
            chp.apply(run.piece(), paragraph, characterStyle);
            String properties = characterRtf(chp);
            for (int cp = run.start(); cp < run.end(); cp++) {
                writeMarksAt(cp);
                writeCharacter(cp, chp, properties);
            }
        }
    }

    private void writeCharacter(int cp, Chp chp, String properties) {
        char character = file.text.charAt(cp);
        boolean inInstruction = !fields.isEmpty() && fields.peek();
        if (character >= 0x13 && character <= 0x15) {
            if (character == 0x13) {
                closeGroup();
                rtf.append("{\\field{\\*\\fldinst ");
                fields.push(true);
            } else if (character == 0x14 && inInstruction) {
                closeGroup();
                rtf.append("}{\\fldrslt ");
                fields.pop();
                fields.push(false);
            } else if (character == 0x15 && !fields.isEmpty()) {
                closeField();
            }
            return;
        }

        // A note or comment holds no other: a damaged file whose story reaches its own reference would repeat it forever.
        Note note = inStory ? null : notes.get(cp);
        if (note != null) {
            closeGroup();
            if (character == 0x02 || !chp.special) {
                rtf.append('{').append(properties);
                if (character == 0x02) {
                    rtf.append("\\chftn");
                } else {
                    escape(character, rtf);
                }
                rtf.append('}');
            }
            rtf.append("{\\footnote").append(note.kind() == 1 ? "\\ftnalt" : "").append(' ');
            writeStory(noteTexts.get(note.kind()).get(note.index()));
            rtf.append('}');
            return;
        }
        Integer index = !inStory && character == 0x05 && chp.special ? comments.get(cp) : null;
        if (index != null) {
            closeGroup();
            CommentText comment = commentTexts.get(index);
            if (!comment.initials().isEmpty()) {
                rtf.append("{\\*\\atnid ").append(escaped(comment.initials())).append('}');
            }
            rtf.append("{\\*\\atnauthor ").append(escaped(comment.author())).append("}\\chatn{\\*\\annotation");
            if (comment.range() != null) {
                rtf.append("{\\*\\atnref ").append(comment.range()).append('}');
            }
            writeStory(comment.text());
            rtf.append('}');
            return;
        }
        if (chp.special && (character == 0x01 || character == 0x08)) {
            closeGroup();
            if (!inInstruction && !chp.fieldData) {
                rtf.append(character == 0x01 ? pictures.inline(chp.pictureFc) : pictures.floating(cp));
                checkSize();
            }
            return;
        }
        String control = switch (character) {
            case '\t' -> "\\tab ";
            case 0x0B -> "\\line ";
            case '\f' -> "\\page ";
            case 0x0E -> "\\column ";
            case 0x1E -> "\\_";
            case 0x1F -> "\\-";
            case 0xA0 -> "\\~";
            default -> null;
        };
        if (control == null && (character < ' ' || (chp.special && character != '('))) {
            return;
        }
        if (control == null && chp.symbolFont >= 0 && chp.special) {
            // A symbol (Insert > Symbol) is shown in its own font, not the run's.
            closeGroup();
            rtf.append('{').append(properties).append("\\f").append(chp.symbolFont).append(' ');
            escape(chp.symbol, rtf);
            rtf.append('}');
            return;
        }
        if (!properties.equals(group)) {
            closeGroup();
            rtf.append('{').append(properties).append(' ');
            group = properties;
        }
        if (control != null) {
            rtf.append(control);
        } else {
            escape(character, rtf);
        }
    }

    /** A note's or comment's text, outside the table the reference stands in. */
    private void writeStory(Range text) {
        int outerRow = rowIndex;
        boolean outerInRow = inRow;
        int outerFields = fields.size();
        rowIndex = -1;
        inRow = false;
        inStory = true;
        writeRange(text.start(), text.end());
        closeFields(outerFields);
        rowIndex = outerRow;
        inRow = outerInRow;
        inStory = false;
    }

    private void closeGroup() {
        if (group != null) {
            rtf.append('}');
            group = null;
        }
    }

    private void writeMarksAt(int cp) {
        List<String> marks = marksBefore.remove(cp);
        if (marks != null) {
            closeGroup();
            marks.forEach(rtf::append);
        }
    }

    private String characterRtf(Chp chp) {
        StringBuilder out = new StringBuilder("\\f").append(chp.font).append("\\fs").append(chp.halfPoints);
        out.append(chp.bold ? "\\b" : "").append(chp.italic ? "\\i" : "").append(chp.strike ? "\\strike" : "").append(chp.doubleStrike ? "\\striked1" : "")
                .append(chp.outline ? "\\outl" : "").append(chp.shadow ? "\\shad" : "").append(chp.smallCaps ? "\\scaps" : "").append(chp.caps ? "\\caps" : "")
                .append(chp.hidden ? "\\v" : "").append(chp.emboss ? "\\embo" : "").append(chp.imprint ? "\\impr" : "");
        out.append(switch (chp.underline) {
            case 0 -> "";
            case 2 -> "\\ulw";
            case 3 -> "\\uldb";
            case 4 -> "\\uld";
            case 7, 39, 23, 55 -> "\\uldash";
            case 11, 27, 43 -> "\\ulwave";
            default -> "\\ul";
        });
        out.append(chp.superscript == 1 ? "\\super" : chp.superscript == 2 ? "\\sub" : "");
        if (chp.position != 0) {
            out.append(chp.position > 0 ? "\\up" : "\\dn").append(Math.abs(chp.position));
        }
        if (chp.spacing != 0) {
            out.append("\\expndtw").append(chp.spacing);
        }
        if (chp.scale != 100) {
            out.append("\\charscalex").append(chp.scale);
        }
        if (chp.color != null) {
            out.append("\\cf").append(color(chp.color));
        }
        if (chp.background != null) {
            out.append("\\chcbpat").append(color(chp.background));
        }
        Integer highlight = DocColors.fromIco(chp.highlight);
        if (highlight != null) {
            out.append("\\highlight").append(color(highlight));
        }
        if (chp.inserted) {
            out.append("\\revised\\revauth").append(chp.insertAuthor).append("\\revdttm").append(chp.insertDate);
        }
        if (chp.deleted) {
            out.append("\\deleted\\revauthdel").append(chp.deleteAuthor).append("\\revdttmdel").append(chp.deleteDate);
        }
        return out.toString();
    }

    private void paragraphRtf(Pap pap, int depth) {
        rtf.append("\\s").append(pap.style).append(switch (pap.alignment) {
            case 1 -> "\\qc";
            case 2 -> "\\qr";
            case 3, 4, 5 -> "\\qj";
            default -> "\\ql";
        });
        rtf.append("\\li").append(pap.left).append("\\ri").append(pap.right).append("\\fi").append(pap.firstLine);
        rtf.append("\\sb").append(pap.before).append("\\sa").append(pap.after);
        if (pap.line != 240 || !pap.multipleLines) {
            rtf.append("\\sl").append(pap.line).append("\\slmult").append(pap.multipleLines ? 1 : 0);
        }
        rtf.append(pap.keep ? "\\keep" : "").append(pap.keepNext ? "\\keepn" : "").append(pap.pageBreakBefore ? "\\pagebb" : "").append(pap.widowControl ? "\\widctlpar" : "\\nowidctlpar");
        if (pap.outline < 9) {
            rtf.append("\\outlinelevel").append(pap.outline);
        }
        rtf.append(pap.rightToLeft ? "\\rtlpar" : "");
        paragraphBorder("\\brdrt", pap.top);
        paragraphBorder("\\brdrl", pap.leftBorder);
        paragraphBorder("\\brdrb", pap.bottom);
        paragraphBorder("\\brdrr", pap.rightBorder);
        if (pap.background != null) {
            rtf.append("\\cbpat").append(color(pap.background));
        }
        for (Pap.Tab tab : pap.tabs) {
            rtf.append(switch (tab.leader()) {
                case 1 -> "\\tldot";
                case 2 -> "\\tlhyph";
                case 3, 4 -> "\\tlul";
                default -> "";
            }).append(switch (tab.kind()) {
                case 1 -> "\\tqc";
                case 2 -> "\\tqr";
                case 3 -> "\\tqdec";
                default -> "";
            }).append("\\tx").append(tab.position());
        }
        if (pap.list > 0) {
            rtf.append("\\ls").append(pap.list).append("\\ilvl").append(pap.level);
        }
        if (depth > 0) {
            rtf.append("\\intbl\\itap").append(depth);
        }
        rtf.append(' ');
    }

    private void paragraphBorder(String word, DocBorder border) {
        if (DocBorder.isVisible(border)) {
            rtf.append(word).append(border(border, color));
        }
    }

    private static String sectionRtf(Sep sep) {
        StringBuilder out = new StringBuilder(switch (sep.breakKind) {
            case 0 -> "\\sbknone";
            case 1 -> "\\sbkcol";
            case 3 -> "\\sbkeven";
            case 4 -> "\\sbkodd";
            default -> "\\sbkpage";
        });
        out.append("\\pgwsxn").append(sep.width).append("\\pghsxn").append(sep.height).append(sep.landscape ? "\\lndscpsxn" : "");
        out.append("\\marglsxn").append(sep.left).append("\\margrsxn").append(sep.right).append("\\margtsxn").append(sep.top).append("\\margbsxn").append(sep.bottom);
        out.append("\\headery").append(sep.header).append("\\footery").append(sep.footer);
        if (sep.columns > 1) {
            out.append("\\cols").append(sep.columns).append("\\colsx").append(sep.columnSpace);
        }
        out.append(sep.titlePage ? "\\titlepg" : "");
        if (sep.restartPages) {
            out.append("\\pgnrestart\\pgnstarts").append(sep.pageStart);
        }
        if (sep.lineModulus > 0) {
            out.append("\\linemod").append(sep.lineModulus).append("\\linex").append(sep.lineDistance).append("\\linestarts").append(sep.lineStart)
                    .append(sep.lineRestart == 0 ? "\\lineppage" : sep.lineRestart == 1 ? "\\linerestart" : "\\linecont");
        }
        return out.toString();
    }

    /** A border's line, width (eighths of a point as twips) and colour after a border word. */
    static String border(DocBorder border, ToIntFunction<Integer> color) {
        return switch (border.type()) {
            case 3 -> "\\brdrdb";
            case 6 -> "\\brdrdot";
            case 7, 8, 9, 22 -> "\\brdrdash";
            default -> "\\brdrs";
        } + "\\brdrw" + Math.max(border.eighths() * 5 / 2, 1) + (border.color() != null ? "\\brdrcf" + color.applyAsInt(border.color()) : "");
    }

    private int color(Integer value) {
        Integer index = colorIndex.get(value);
        if (index == null) {
            colors.add(value);
            index = colors.size();
            colorIndex.put(value, index);
        }
        return index;
    }

    /** A character as RTF: plain ASCII as itself, the rest as a Unicode escape with no substitute (uc0). */
    static void escape(char character, StringBuilder rtf) {
        if (character == '\\' || character == '{' || character == '}') {
            rtf.append('\\').append(character);
        } else if (character >= ' ' && character < 0x7F) {
            rtf.append(character);
        } else {
            rtf.append("\\u").append((short) character).append(' ');
        }
    }

    static String escaped(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            if (text.charAt(index) >= ' ') {
                escape(text.charAt(index), out);
            }
        }
        return out.toString();
    }

    /** A name in a font, style or author table, where a semicolon would end the entry. */
    private static String name(String text) {
        return escaped(text.replace(';', ','));
    }

    private String fonts() {
        StringBuilder out = new StringBuilder("{\\fonttbl");
        byte[] table = file.tableSlice(DocFile.STTBF_FFN);
        int count = table.length >= 4 ? DocFile.u16(table, 0) : 0;
        int at = 4;
        for (int index = 0; index < count && at < table.length; index++) {
            int end = at + 1 + (table[at] & 0xFF);
            if (end > table.length) {
                break;
            }
            int length = 0;
            while (at + 40 + length * 2 + 1 < end && DocFile.u16(table, at + 40 + length * 2) != 0) {
                length++;
            }
            out.append("{\\f").append(index).append("\\fnil\\fcharset").append(end - at > 4 ? table[at + 4] & 0xFF : 0).append(' ')
                    .append(length > 0 ? name(DocFile.utf16(table, at + 40, length)) : "").append(";}");
            at = end;
        }
        return out.append('}').toString();
    }

    private String styleSheet() {
        StringBuilder out = new StringBuilder("{\\stylesheet");
        for (int istd = 0; istd < styles.count(); istd++) {
            String name = styles.isParagraph(istd) ? styles.name(istd) : "";
            if (!name.isEmpty()) {
                int outline = styles.paragraph(istd).pap().outline;
                out.append("{\\s").append(istd).append(outline < 9 ? "\\outlinelevel" + outline : "").append(' ').append(name(name)).append(";}");
            }
        }
        return out.append('}').toString();
    }

    private String revisionTable() {
        List<DocStrings.Entry> authors = DocStrings.read(file.tableSlice(DocFile.STTBF_RMARK));
        if (authors.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder("{\\*\\revtbl");
        authors.forEach(author -> out.append('{').append(name(author.text())).append(";}"));
        return out.append('}').toString();
    }

    private List<SectionEnd> readSections() {
        List<SectionEnd> sections = new ArrayList<>();
        byte[] plc = file.tableSlice(DocFile.PLCF_SED);
        int count = plc.length >= 4 ? (plc.length - 4) / 16 : 0;
        for (int index = 0; index < count; index++) {
            int end = DocFile.i32(plc, (index + 1) * 4);
            int fcSepx = DocFile.i32(plc, (count + 1) * 4 + index * 12 + 2);
            Sep sep = new Sep();
            if (fcSepx >= 0 && fcSepx <= file.word.length - 2) {
                int size = (short) DocFile.u16(file.word, fcSepx);
                if (size > 0 && fcSepx + 2 + size <= file.word.length) {
                    sep.apply(Arrays.copyOfRange(file.word, fcSepx + 2, fcSepx + 2 + size));
                }
            }
            sections.add(new SectionEnd(end, sep));
            sectionEnds.add(end);
        }
        if (sections.isEmpty() || sections.getLast().end() < file.ccp[0]) {
            sections.add(new SectionEnd(file.ccp[0], sections.isEmpty() ? new Sep() : sections.getLast().sep()));
        }
        return sections;
    }

    private List<Range> readHeaders() {
        List<Range> stories = new ArrayList<>();
        byte[] plc = file.tableSlice(DocFile.PLCF_HDD);
        int start = file.storyStart(2);
        for (int index = 0; index + 1 < plc.length / 4; index++) {
            stories.add(new Range(start + DocFile.i32(plc, index * 4), start + DocFile.i32(plc, (index + 1) * 4)));
        }
        return stories;
    }

    private void writeHeaders(List<Range> stories, int section, Sep sep) {
        for (int kind = 0; kind < 6; kind++) {
            int index = 6 + section * 6 + kind;
            if (index >= stories.size() || (kind < 4 && kind % 2 == 0 && !file.facingPages()) || (kind >= 4 && !sep.titlePage)) {
                continue;
            }
            Range story = stories.get(index);
            if (story.end() <= story.start() || story.end() > file.text.length()) {
                continue;
            }

            // Each story ends with an extra guard paragraph mark (LibreOffice reads it the same way); a story of
            // the guard alone is an empty header, while one of length zero inherits the previous section's.
            rtf.append('{').append(BAND_WORDS[kind]).append(' ');
            rowIndex = -1;
            inRow = false;
            int open = fields.size();
            writeRange(story.start(), story.end() - 1);
            closeFields(open);
            rtf.append('}');
        }
        rowIndex = -1;
        inRow = false;
    }

    private void readNotes() {
        readNotes(0, DocFile.PLCFFND_REF, DocFile.PLCFFND_TXT, 1);
        readNotes(1, DocFile.PLCFEND_REF, DocFile.PLCFEND_TXT, 5);
    }

    private void readNotes(int kind, int referenceEntry, int textEntry, int story) {
        byte[] references = file.tableSlice(referenceEntry);
        byte[] texts = file.tableSlice(textEntry);
        int count = references.length >= 4 ? (references.length - 4) / 6 : 0;
        int start = file.storyStart(story);
        for (int index = 0; index < count && (index + 2) * 4 <= texts.length; index++) {
            notes.putIfAbsent(DocFile.i32(references, index * 4), new Note(kind, index));
            noteTexts.get(kind).add(storyRange(start, texts, index));
        }
    }

    private void readComments() {
        byte[] references = file.tableSlice(DocFile.PLCFAND_REF);
        byte[] texts = file.tableSlice(DocFile.PLCFAND_TXT);
        int count = references.length >= 4 ? (references.length - 4) / 34 : 0;
        int start = file.storyStart(4);
        List<String> authors = new ArrayList<>();
        byte[] owners = file.tableSlice(DocFile.GRP_XST_ATN_OWNERS);
        for (int at = 0; at + 2 <= owners.length;) {
            int length = DocFile.u16(owners, at);
            authors.add(at + 2 + length * 2 <= owners.length ? DocFile.utf16(owners, at + 2, length) : "");
            at += 2 + length * 2;
        }

        // The ranges comments mark: annotation bookmarks, each with the tag its comment names.
        Map<Integer, Range> ranges = new HashMap<>();
        List<DocStrings.Entry> tags = DocStrings.read(file.tableSlice(DocFile.STTBF_ATN_BKMK));
        byte[] starts = file.tableSlice(DocFile.PLCF_ATN_BKF);
        byte[] ends = file.tableSlice(DocFile.PLCF_ATN_BKL);
        int startCount = starts.length >= 4 ? (starts.length - 4) / 8 : 0;
        int endCount = ends.length >= 4 ? (ends.length - 4) / 4 : 0;
        for (int index = 0; index < startCount && index < tags.size(); index++) {
            int end = Sprms.signed(starts, (startCount + 1) * 4 + index * 4);
            if (end >= 0 && end < endCount && tags.get(index).extra().length >= 6) {
                ranges.put(DocFile.i32(tags.get(index).extra(), 2), new Range(DocFile.i32(starts, index * 4), DocFile.i32(ends, end * 4)));
            }
        }
        for (int index = 0; index < count && (index + 2) * 4 <= texts.length; index++) {
            int atrd = (count + 1) * 4 + index * 30;
            String initials = DocFile.utf16(references, atrd + 2, Math.min(DocFile.u16(references, atrd), 9));
            int owner = Sprms.signed(references, atrd + 20);
            int tag = DocFile.i32(references, atrd + 26);
            Range marked = tag != -1 ? ranges.get(tag) : null;
            if (marked != null) {
                addMark(marked.start(), "{\\*\\atrfstart " + tag + "}");
                addMark(marked.end(), "{\\*\\atrfend " + tag + "}");
            }

            // shortcut: no comment dates (ATRDPost10 is not parsed); read them when a user misses them.
            comments.putIfAbsent(DocFile.i32(references, index * 4), commentTexts.size());
            commentTexts.add(new CommentText(storyRange(start, texts, index), initials, owner >= 0 && owner < authors.size() ? authors.get(owner) : "", marked != null ? String.valueOf(tag) : null));
        }
    }

    /** A story's text range from its PLC, kept inside the text. */
    private Range storyRange(int start, byte[] plc, int index) {
        int from = Math.clamp(start + DocFile.i32(plc, index * 4), 0, file.text.length());
        return new Range(from, Math.clamp(start + DocFile.i32(plc, (index + 1) * 4), from, file.text.length()));
    }

    private void readBookmarks() {
        List<DocStrings.Entry> names = DocStrings.read(file.tableSlice(DocFile.STTBF_BKMK));
        byte[] starts = file.tableSlice(DocFile.PLCF_BKF);
        byte[] ends = file.tableSlice(DocFile.PLCF_BKL);
        int startCount = starts.length >= 4 ? (starts.length - 4) / 8 : 0;
        int endCount = ends.length >= 4 ? (ends.length - 4) / 4 : 0;
        for (int index = 0; index < startCount && index < names.size(); index++) {
            String name = escaped(names.get(index).text());
            int end = Sprms.signed(starts, (startCount + 1) * 4 + index * 4);
            addMark(DocFile.i32(starts, index * 4), "{\\*\\bkmkstart " + name + "}");
            if (end >= 0 && end < endCount) {
                addMark(DocFile.i32(ends, end * 4), "{\\*\\bkmkend " + name + "}");
            }
        }
    }

    private void addMark(int cp, String mark) {
        marksBefore.computeIfAbsent(cp, key -> new ArrayList<>()).add(mark);
    }
}
