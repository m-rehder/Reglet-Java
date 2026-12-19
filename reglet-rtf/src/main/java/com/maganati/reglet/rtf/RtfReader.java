package com.maganati.reglet.rtf;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.Comment;
import com.maganati.reglet.CommentEnd;
import com.maganati.reglet.DateField;
import com.maganati.reglet.DocPropertyField;
import com.maganati.reglet.DocVariableField;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Field;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.FormField;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.HorizontalAnchor;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageConversion;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.IndexEntry;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineNumberRestart;
import com.maganati.reglet.LineNumbering;
import com.maganati.reglet.LineSpacing;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.ListSuffix;
import com.maganati.reglet.NoteKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageRefField;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.SectionStartType;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TabStopAlignment;
import com.maganati.reglet.TabStopLeader;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCellVerticalAlignment;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextEffects;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.TrackedChange;
import com.maganati.reglet.TrackedChangeEnd;
import com.maganati.reglet.TrackedChangeKind;
import com.maganati.reglet.VerticalAnchor;
import com.maganati.reglet.internal.BlockCollector;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.Charsets;
import com.maganati.reglet.internal.ImageMetadataReader;
import com.maganati.reglet.internal.ImageReading;
import com.maganati.reglet.internal.Lcids;
import com.maganati.reglet.internal.ListIndents;
import com.maganati.reglet.internal.ListNumbers;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.rtf.RtfFormats.Border;
import com.maganati.reglet.rtf.RtfFormats.CharFormat;
import com.maganati.reglet.rtf.RtfFormats.OldList;
import com.maganati.reglet.rtf.RtfFormats.PageSetup;
import com.maganati.reglet.rtf.RtfFormats.ParaFormat;
import com.maganati.reglet.rtf.RtfTables.CellDefinition;
import com.maganati.reglet.rtf.RtfTables.RowDefinition;
import com.maganati.reglet.rtf.RtfTables.TableBuilder;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The RTF reader: a tokenizer over the bytes and an interpreter with a stack of group states, as the specification
 * describes it. Text flows into the current context (body, note, header or footer) and becomes runs, paragraphs, list
 * items and table cells; the header tables (fonts, colours, styles, lists, revision authors) are read on the way.
 */
final class RtfReader {
    private static final int MAX_GROUP_DEPTH = 1024;
    private static final int MAX_TABLE_DEPTH = 64;
    private static final int MAX_TAB_STOPS = 64;
    private static final int MAX_CELLS_PER_ROW = 1000;
    private static final int DEFAULT_SIZE = 24;

    private static final Set<String> STARRED_DESTINATIONS = Set.of("userprops", "propname", "staticval", "docvar", "revtbl", "listtable", "list", "listlevel", "leveltext",
            "listoverridetable", "listoverride", "defchp", "fldinst", "shppict", "ud", "upr", "shpinst", "nesttableprops",
            "bkmkstart", "bkmkend", "atnid", "atnauthor", "atrfstart", "atrfend", "annotation", "atnref", "atndate", "pn",
            "xe", "footnote", "field", "fldrslt", "pict", "shp", "object", "result");

    private enum Destination {
        BODY, SKIP, FONT_TABLE, COLOR_TABLE, STYLE_SHEET, INFO, INFO_TEXT, CREATION_TIME, USER_PROPERTIES, PROPERTY_NAME, PROPERTY_VALUE, PARTS, PART,
        LIST_TABLE, LIST, LIST_LEVEL, LEVEL_TEXT, LIST_OVERRIDE_TABLE, LIST_OVERRIDE, DEFAULT_CHARACTER, FIELD_GROUP, FIELD_INSTRUCTION, PICTURE, SHAPE_INSTANCE,
        NEST_TABLE_PROPERTIES, BOOKMARK_START, BOOKMARK_END, INDEX_ENTRY, ANNOTATION_ID, ANNOTATION_AUTHOR, ANNOTATION, ANNOTATION_REFERENCE, ANNOTATION_DATE,
        RANGE_START, RANGE_END, OLD_LIST, SHAPE_NAME, SHAPE_VALUE
    }

    private enum ContextKind { BODY, NOTE, BAND, TEXT_BOX }

    private enum BorderTarget { TOP, LEFT, BOTTOM, RIGHT, BOX, CHARACTER, CELL_TOP, CELL_LEFT, CELL_BOTTOM, CELL_RIGHT }

    private record Font(String name, int codePage) {}

    private record NamedStyle(String name, int outline) {}

    private record StyleFormat(ParaFormat para, CharFormat character) {}

    private record Revision(int kind, int author, long date) {}

    private record OpenRevision(Revision key, int id) {}

    private record Indent(int left, int depth) {}

    private record OpenContents(Context context, int paragraphs, String instruction) {}

    /** A place text flows into: the body, a note, a header or a footer. */
    private static final class Context {
        final ContextKind kind;
        final BlockCollector blocks = new BlockCollector();
        List<Inline> inlines = new ArrayList<>();
        final StringBuilder run = new StringBuilder();
        CharFormat runFormat = CharFormat.PLAIN;
        final List<TableBuilder> tables = new ArrayList<>();

        // Per context: a table in a footnote must not take the definition of the row around it.
        final Map<Integer, RowDefinition> rows = new HashMap<>();
        OpenRevision revision;
        int paragraphs;
        Indent listIndent;

        Context(ContextKind kind) {
            this.kind = kind;
        }
    }

    private static final class FieldBuilder {
        final Context context;
        final int start;
        final int paragraphs;
        final StringBuilder instruction = new StringBuilder();

        FieldBuilder(Context context) {
            this.context = context;
            start = context.inlines.size();
            paragraphs = context.paragraphs;
        }
    }

    /** A shape ({@code \shp}): its place in twips, wrapping, properties ({@code \sp}) and the text of a text box. */
    private static final class ShapeBuilder {
        int left;
        int top;
        int right;
        int bottom;
        int wrap = 2;
        boolean behind;
        HorizontalAnchor horizontal = HorizontalAnchor.COLUMN;
        VerticalAnchor vertical = VerticalAnchor.PARAGRAPH;
        String name;
        final Map<String, String> properties = new HashMap<>();
        List<Block> content;
    }

    private static final class PictureBuilder {
        final ByteArrayOutputStream data = new ByteArrayOutputStream();
        private int high = -1;
        ImageMediaType kind;

        /** An EMF ({@code \emfblip}) or WMF ({@code \wmetafile}), translated to SVG. */
        boolean metafile;
        int width;
        int height;
        int scaleX;
        int scaleY;

        void addHex(byte[] text, int start, int end) {
            for (int i = start; i < end; i++) {
                int nibble = hex(text[i]);
                if (nibble < 0) {
                    continue;
                }
                if (high < 0) {
                    high = nibble;
                } else {
                    data.write(high << 4 | nibble);
                    high = -1;
                }
            }
        }
    }

    private static final class Annotation {
        final String initials;
        final String author;
        String reference;
        OffsetDateTime date;
        final List<StringBuilder> paragraphs = new ArrayList<>(List.of(new StringBuilder()));

        Annotation(String initials, String author) {
            this.initials = initials;
            this.author = author;
        }
    }

    private static final class ListEntry {
        int id;
        final List<LevelEntry> levels = new ArrayList<>();
    }

    private static final class LevelEntry {
        int format;
        int start = 1;
        int follow;
        String text = "";
        boolean bold;
        int color;
        int font = -1;
        boolean legal;

        /** The level's indents in twips; null when it has none. */
        Integer left;
        Integer first;

        /** {@code \levelold}: Word 6's numbering, laid out by the next two. */
        boolean old;
        int oldIndent;
        int oldSpace;
    }

    /** The state of a group. */
    private static final class State implements Cloneable {
        Destination destination = Destination.BODY;
        boolean opened;

        // The group is an entry of the font table or style sheet.
        boolean entry;
        boolean starred;
        boolean ignoreText;
        boolean endnote;
        int uc = 1;
        CharFormat character = CharFormat.PLAIN;
        ParaFormat para = ParaFormat.EMPTY;
        StringBuilder text;
        String key;
        List<String> parts;
        Context context;
        Context openedContext;
        FieldBuilder field;
        PictureBuilder picture;
        Annotation annotation;
        // The shape a \shp group builds; shapeOwner marks the group that finishes it.
        ShapeBuilder shape;
        boolean shapeOwner;

        State copy() {
            try {
                State copy = (State) clone();
                copy.opened = false;
                copy.shapeOwner = false;
                copy.entry = false;
                copy.starred = false;
                copy.openedContext = null;
                return copy;
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    private final byte[] data;
    private final boolean collecting;
    private final Map<String, Annotation> annotations;
    private final Set<String> warnings = new LinkedHashSet<>();
    private final Deque<State> stack = new ArrayDeque<>();
    private State state = new State();
    private int pos;
    private int skip;

    // Undecoded bytes of the text and the code page they are in.
    private byte[] pending = new byte[256];
    private int pendingLength;
    private int pendingCodePage;

    // Header tables.
    private final Map<Integer, Font> fonts = new HashMap<>();
    private int fontId;
    private int fontCodePage;
    private final List<Color> colors = new ArrayList<>();
    private int red;
    private int green;
    private int blue;
    private boolean colorSet;
    private final TreeMap<Integer, NamedStyle> styles = new TreeMap<>();

    // The formatting a paragraph style of the style sheet gives (Word writes each style's whole formatting there).
    private final Map<Integer, StyleFormat> styleFormats = new HashMap<>();
    private int styleNumber;
    private boolean styleIsParagraph;
    private final Map<Integer, ListEntry> lists = new HashMap<>();
    private final Map<Integer, Integer> overrides = new HashMap<>();
    private ListEntry list;
    private LevelEntry level;
    private int overrideList;
    private int overrideNumber;
    private final Map<String, NumberingDefinition> definitions = new LinkedHashMap<>();
    private final List<String> authors = new ArrayList<>();
    private int codePage = 1252;
    private int defaultFont = -1;
    private int defaultSize = DEFAULT_SIZE;
    private int language;
    private boolean facing;
    private boolean htmlAutoSpacing;

    // Document properties.
    private final Map<String, String> info = new HashMap<>();
    private final Map<String, String> properties = new LinkedHashMap<>();
    private final Map<String, String> variables = new LinkedHashMap<>();
    private String propertyName;
    private final int[] time = new int[5];
    private OffsetDateTime created;

    // Sections.
    private final PageSetup page = new PageSetup();
    private PageSetup section = new PageSetup();
    private final List<Section> sections = new ArrayList<>();
    private final Map<String, HeaderFooter> bands = new HashMap<>();
    private final Map<String, HeaderFooter> inherited = new HashMap<>();
    private Context body = new Context(ContextKind.BODY);

    // A table of contents whose field closed inside its last entry: the entry's paragraph ends it (the paragraphs include it).
    private OpenContents openContents;

    // Tables: the row being defined and the last definition of each depth.
    private final RtfTables tables = new RtfTables(this::colorAt);
    private RowDefinition row;
    private CellDefinition cell = new CellDefinition();
    private BorderTarget borderTarget;
    private Border border;
    private TabStopAlignment tabAlignment = TabStopAlignment.LEFT;
    private TabStopLeader tabLeader = TabStopLeader.NONE;

    // Older lists (\pn), for the paragraph until the next \pard.
    private OldList oldList = new OldList();

    // Comments, tracked changes and counters.
    private String annotationInitials;
    private String annotationAuthor;
    private final Map<String, Integer> commentIds = new HashMap<>();
    private final Set<String> rangeStarts = new HashSet<>();
    private int nextComment = 1;
    private int nextRevision = 1;
    private long textLength;
    private int blocks;
    private long mediaBytes;
    private final ReaderGuard.MediaBudget media = new ReaderGuard.MediaBudget();

    private RtfReader(byte[] data, Map<String, Annotation> annotations) {
        this.data = data;
        collecting = annotations == null;
        this.annotations = collecting ? new HashMap<>() : annotations;
        state.context = body;
    }

    static ReadResult read(byte[] data) {
        int start = 0;
        while (start < data.length && " \r\n\t".indexOf(data[start]) >= 0) {
            start++;
        }
        if (data.length - start < 5 || !new String(data, start, 5, StandardCharsets.ISO_8859_1).equals("{\\rtf")) {
            throw new DocumentValidationException("RTF: the file does not start with {\\rtf.", "input");
        }

        // A comment's author and text follow the range it marks: a first pass collects them when there are ranges.
        Map<String, Annotation> annotations = new HashMap<>();
        if (new String(data, StandardCharsets.ISO_8859_1).contains("atrfstart")) {
            RtfReader first = new RtfReader(data, null);
            first.parse();
            annotations = first.annotations;
        }
        return new RtfReader(data, annotations).parse();
    }

    // ---- tokenizer ----

    private ReadResult parse() {
        int steps = 0;
        while (pos < data.length) {
            if ((++steps & 4095) == 0) {
                Cancellation.check();
            }
            switch (data[pos]) {
                case '{' -> {
                    pos++;
                    groupStart();
                }
                case '}' -> {
                    pos++;
                    groupEnd();
                }
                case '\\' -> control();
                case '\r', '\n' -> pos++;
                default -> {
                    int start = pos;
                    while (pos < data.length && "{}\\\r\n".indexOf(data[pos]) < 0) {
                        pos++;
                    }
                    plainBytes(start, pos);
                }
            }
        }
        flushBytes();
        while (!stack.isEmpty()) {
            groupEnd();
        }
        return finish();
    }

    private void control() {
        pos++;
        if (pos >= data.length) {
            return;
        }
        if (!isLetter(data[pos])) {
            symbol((char) (data[pos++] & 0xFF));
            return;
        }
        int start = pos;
        while (pos < data.length && isLetter(data[pos])) {
            pos++;
        }
        String word = new String(data, start, Math.min(pos - start, 32), StandardCharsets.ISO_8859_1);
        Integer parameter = null;
        boolean negative = pos + 1 < data.length && data[pos] == '-' && isDigit(data[pos + 1]);
        if (negative) {
            pos++;
        }
        if (pos < data.length && isDigit(data[pos])) {
            long value = 0;
            while (pos < data.length && isDigit(data[pos])) {
                value = Math.min(value * 10 + (data[pos] - '0'), Integer.MAX_VALUE);
                pos++;
            }
            parameter = (int) (negative ? -value : value);
        }
        if (pos < data.length && data[pos] == ' ') {
            pos++;
        }
        if (word.equals("bin")) {
            // Binary data: the parameter counts the bytes that follow.
            int length = Math.clamp(parameter != null ? parameter : 0, 0, data.length - pos);
            if (skip == 0 && state.destination == Destination.PICTURE && state.picture != null) {
                state.picture.data.write(data, pos, length);
            }
            pos += length;
            return;
        }
        if (skip > 0) {
            skip--;
            return;
        }
        flushBytes();
        word(word, parameter);
    }

    private void symbol(char symbol) {
        int value = -1;
        if (symbol == '\'') {
            if (pos + 1 < data.length && hex(data[pos]) >= 0 && hex(data[pos + 1]) >= 0) {
                value = hex(data[pos]) << 4 | hex(data[pos + 1]);
                pos += 2;
            }
        }
        if (skip > 0) {
            skip--;
            return;
        }
        switch (symbol) {
            case '\'' -> {
                if (value >= 0) {
                    addByte((byte) value);
                }
            }
            case '\\', '{', '}' -> addByte((byte) symbol);
            case '*' -> state.starred = true;
            case '~' -> text("\u00A0");
            case '-' -> text("\u00AD");
            case '_' -> text("\u2011");
            case '\r', '\n' -> {
                flushBytes();
                word("par", null);
            }
            case '\t' -> text("\t");
            default -> { }
        }
    }

    private void plainBytes(int from, int end) {
        int skipped = Math.min(skip, end - from);
        skip -= skipped;
        int start = from + skipped;
        if (state.destination == Destination.PICTURE) {
            if (state.picture != null) {
                state.picture.addHex(data, start, end);
            }
            return;
        }
        for (int i = start; i < end; i++) {
            addByte(data[i]);
        }
    }

    private void addByte(byte value) {
        if (state.destination == Destination.SKIP || state.ignoreText) {
            return;
        }
        if (state.destination == Destination.PICTURE) {
            if (state.picture != null) {
                state.picture.addHex(new byte[] {value}, 0, 1);
            }
            return;
        }
        int current = codePage();
        if (pendingLength > 0 && current != pendingCodePage) {
            flushBytes();
        }
        if (pendingLength == pending.length) {
            pending = Arrays.copyOf(pending, pending.length * 2);
        }
        pendingCodePage = current;
        pending[pendingLength++] = value;
    }

    private void flushBytes() {
        if (pendingLength > 0) {
            byte[] bytes = Arrays.copyOf(pending, pendingLength);
            pendingLength = 0;
            text(decode(pendingCodePage, bytes));
        }
    }

    private int codePage() {
        if (state.destination == Destination.FONT_TABLE) {
            return fontCodePage == 0 ? codePage : fontCodePage;
        }
        Font font = fonts.get(state.character.font < 0 ? defaultFont : state.character.font);
        return font != null && font.codePage() != 0 ? font.codePage() : codePage;
    }

    private String decode(int page, byte[] bytes) {
        if (page == 65001) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        if (page == 1200) {
            return new String(bytes, StandardCharsets.UTF_16LE);
        }
        if (!Charsets.isKnown(page)) {
            warn("RTF: code page " + page + " is not known; its text is read as Windows-1252.");
        }
        return Charsets.decode(page, bytes);
    }

    private static boolean isLetter(byte value) {
        return (value >= 'a' && value <= 'z') || (value >= 'A' && value <= 'Z');
    }

    private static boolean isDigit(byte value) {
        return value >= '0' && value <= '9';
    }

    private static int hex(byte value) {
        return value < 0 ? -1 : Character.digit(value, 16);
    }

    // ---- groups ----

    private void groupStart() {
        flushBytes();
        skip = 0;
        if (stack.size() >= MAX_GROUP_DEPTH) {
            throw new DocumentValidationException("RTF: the groups are nested too deeply.", "input");
        }
        State parent = state;
        stack.push(parent);
        state = parent.copy();

        // An entry of a table in the header is a group of its own; a group inside an entry (\panose, \falt, \keycode) is not.
        boolean entry = !parent.entry && (parent.destination == Destination.FONT_TABLE || parent.destination == Destination.STYLE_SHEET);
        if (entry || parent.destination == Destination.PARTS) {
            state.text = new StringBuilder();
            state.opened = true;
            state.entry = entry;
        }
        if (parent.destination == Destination.PARTS) {
            state.destination = Destination.PART;
        } else if (entry && parent.destination == Destination.FONT_TABLE) {
            fontCodePage = 0;
        } else if (entry) {
            styleNumber = 0;
            styleIsParagraph = true;
        }
    }

    private void groupEnd() {
        flushBytes();
        skip = 0;
        if (stack.isEmpty()) {
            return;
        }
        State closing = state;
        Context context = closing.openedContext;
        if (context != null && (!context.run.isEmpty() || !context.inlines.isEmpty())) {
            // The last paragraph of a note or band often has no \par.
            endParagraph(null);
        }
        state = stack.pop();
        if (closing.opened) {
            close(closing);
        }
    }

    private void close(State closing) {
        if (closing.openedContext != null) {
            closeContext(closing, closing.openedContext);
            return;
        }
        if (closing.shapeOwner && closing.shape != null) {
            finishShape(closing.shape);
            return;
        }
        if (closing.field != null && closing.destination == Destination.FIELD_GROUP) {
            finishField(closing.field);
            return;
        }
        String text = closing.text != null ? closing.text.toString() : "";
        String trimmed = NetText.trim(text);
        switch (closing.destination) {
            case FONT_TABLE -> {
                if (!trimmed.isEmpty()) {
                    addFont(text);
                }
            }
            case STYLE_SHEET -> {
                String name = NetText.trim(beforeSemicolon(text));
                if (styleIsParagraph && !name.isEmpty()) {
                    styles.put(styleNumber, new NamedStyle(name, closing.para.outline));
                    styleFormats.put(styleNumber, new StyleFormat(closing.para, closing.character));
                }
            }
            case INFO_TEXT -> info.put(closing.key, trimmed);
            case CREATION_TIME -> created = date(time[0], time[1], time[2], time[3], time[4]);
            case PROPERTY_NAME -> propertyName = trimmed;
            case PROPERTY_VALUE -> {
                if (propertyName != null && !propertyName.isEmpty()) {
                    properties.put(propertyName, text);
                }
            }
            case PART -> {
                if (state.parts != null) {
                    state.parts.add(text);
                }
            }
            case PARTS -> {
                if (closing.key.equals("revtbl")) {
                    closing.parts.forEach(author -> authors.add(NetText.trim(author.replaceFirst(";+\\z", ""))));
                } else if (closing.parts.size() >= 2) {
                    variables.put(NetText.trim(closing.parts.get(0)), closing.parts.get(1));
                }
            }
            case LIST_LEVEL -> {
                if (list != null && level != null) {
                    level.bold = closing.character.bold;
                    level.color = closing.character.color;
                    level.font = closing.character.font;
                    list.levels.add(level);
                    level = null;
                }
            }
            case LEVEL_TEXT -> {
                if (level != null) {
                    level.text = text;
                }
            }
            case LIST -> {
                if (list != null) {
                    lists.put(list.id, list);
                    list = null;
                }
            }
            case LIST_OVERRIDE -> overrides.put(overrideNumber, overrideList);
            case DEFAULT_CHARACTER -> {
                if (closing.character.size > 0) {
                    defaultSize = closing.character.size;
                }
                if (closing.character.font >= 0) {
                    defaultFont = closing.character.font;
                }
            }
            case PICTURE -> {
                if (closing.picture != null) {
                    addPicture(closing.picture);
                }
            }
            case BOOKMARK_START -> addBookmark(trimmed, false);
            case BOOKMARK_END -> addBookmark(trimmed, true);
            case INDEX_ENTRY -> {
                if (!trimmed.isEmpty()) {
                    try {
                        inline(indexEntry(text));
                    } catch (IllegalArgumentException refused) {
                        warn("RTF: an index entry the model cannot hold is left out.");
                    }
                }
            }
            case SHAPE_NAME -> {
                if (closing.shape != null) {
                    closing.shape.name = trimmed;
                }
            }
            case SHAPE_VALUE -> {
                if (closing.shape != null && closing.shape.name != null) {
                    closing.shape.properties.put(closing.shape.name, trimmed);
                }
            }
            case ANNOTATION_ID -> annotationInitials = trimmed;
            case ANNOTATION_AUTHOR -> annotationAuthor = trimmed;
            case ANNOTATION_REFERENCE -> {
                if (closing.annotation != null) {
                    closing.annotation.reference = trimmed;
                }
            }
            case ANNOTATION_DATE -> {
                if (closing.annotation != null) {
                    closing.annotation.date = trimmed.matches("[+-]?[0-9]{1,18}") ? dttm(Long.parseLong(trimmed)) : null;
                }
            }
            case ANNOTATION -> {
                if (closing.annotation != null) {
                    finishAnnotation(closing.annotation);
                }
            }
            case RANGE_START -> commentStart(trimmed);
            case RANGE_END -> {
                if (commentIds.containsKey(trimmed)) {
                    inline(new CommentEnd(commentIds.get(trimmed)));
                }
            }
            default -> { }
        }
    }

    private static String beforeSemicolon(String text) {
        int end = text.indexOf(';');
        return end < 0 ? text : text.substring(0, end);
    }

    private static IndexEntry indexEntry(String text) {
        int colon = text.indexOf(':');
        return colon < 0 ? new IndexEntry(text, null) : new IndexEntry(text.substring(0, colon), text.substring(colon + 1));
    }

    // ---- control words ----

    private void word(String word, Integer parameter) {
        int value = parameter != null ? parameter : 0;
        boolean on = parameter == null || parameter != 0;
        if (state.starred) {
            state.starred = false;
            if (!STARRED_DESTINATIONS.contains(word)) {
                state.destination = Destination.SKIP;
                return;
            }
        }
        if (state.destination == Destination.SKIP || destinations(word) || special(word, value, on)) {
            return;
        }
        if ((word.equals("up") || word.equals("dn")) && parameter == null) {
            value = 6;
        }
        if (shapeWord(word, value) || picture(word, value) || headerWord(word, value) || characterWord(word, value, on) || paragraphWord(word, value) || tableWord(word, value) || sectionWord(word, value)) {
            return;
        }
        switch (word) {
            case "par" -> {
                if (state.destination == Destination.ANNOTATION) {
                    state.annotation.paragraphs.add(new StringBuilder());
                } else if (state.destination == Destination.BODY) {
                    endParagraph(null);
                }
            }
            case "sect" -> {
                if (state.destination == Destination.BODY && state.context == body) {
                    endSection();
                }
            }
            case "page" -> pageBreak(new PageBreak());
            case "column" -> pageBreak(new ColumnBreak());
            case "cell" -> endCell(false);
            case "nestcell" -> endCell(true);
            case "row" -> endRow(false);
            case "nestrow" -> endRow(true);
            case "u" -> {
                text(String.valueOf((char) Math.clamp(value, Short.MIN_VALUE, 0xFFFF)));
                skip = state.uc;
            }
            case "uc" -> state.uc = Math.clamp(value, 0, 16);
            case "tab" -> text("\t");
            // In a field code a line break is the line separator the writer turned into \line.
            case "line" -> text(state.destination == Destination.FIELD_INSTRUCTION ? "\u2028" : "\n");
            case "emdash" -> text("\u2014");
            case "endash" -> text("\u2013");
            case "bullet" -> text("\u2022");
            case "lquote" -> text("\u2018");
            case "rquote" -> text("\u2019");
            case "ldblquote" -> text("\u201C");
            case "rdblquote" -> text("\u201D");
            case "emspace" -> text("\u2003");
            case "enspace" -> text("\u2002");
            case "qmspace" -> text("\u2005");
            case "zwj" -> text("\u200D");
            case "zwnj" -> text("\u200C");
            case "ltrmark" -> text("\u200E");
            case "rtlmark" -> text("\u200F");
            case "chpgn" -> inline(new PageNumberField());
            case "chdate" -> inline(new DateField());
            case "ftnalt" -> state.endnote = true;
            case "red" -> {
                red = value;
                colorSet = true;
            }
            case "green" -> {
                green = value;
                colorSet = true;
            }
            case "blue" -> {
                blue = value;
                colorSet = true;
            }
            case "listid" -> {
                if (state.destination == Destination.LIST && list != null) {
                    list.id = value;
                } else if (state.destination == Destination.LIST_OVERRIDE) {
                    overrideList = value;
                }
            }
            default -> listWord(word, value);
        }
    }

    /** The words that mean something of their own in a creation time, a list override or a list level. */
    private boolean special(String word, int value, boolean on) {
        if (state.destination == Destination.CREATION_TIME) {
            int part = List.of("yr", "mo", "dy", "hr", "min").indexOf(word);
            if (part >= 0) {
                time[part] = value;
                return true;
            }
        }
        if (state.destination == Destination.LIST_OVERRIDE && word.equals("ls")) {
            overrideNumber = value;
            return true;
        }

        // A list level's indents and Word 6's numbering (\levelold: with a \levelindent the text starts at the
        // paragraph's indent as after a tab, with none it follows the number after \levelspace).
        if (state.destination == Destination.LIST_LEVEL && level != null) {
            switch (word) {
                case "li", "lin" -> level.left = value;
                case "fi" -> level.first = value;
                case "levelold" -> level.old = on;
                case "levelindent" -> level.oldIndent = value;
                case "levelspace" -> level.oldSpace = value;
                default -> {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private void listWord(String word, int value) {
        if (word.startsWith("level")) {
            if (level != null) {
                switch (word) {
                    case "levelnfc", "levelnfcn" -> level.format = value;
                    case "levelstartat" -> level.start = value;
                    case "levelfollow" -> level.follow = value;
                    case "levellegal" -> level.legal = value != 0;
                    default -> { }
                }
            }
            return;
        }
        switch (word) {
            case "pnlvlblt" -> {
                oldList.active = true;
                oldList.bullet = true;
            }
            case "pnlvlbody" -> {
                oldList.active = true;
                oldList.bullet = false;
            }
            case "pnlvlcont" -> {
                oldList.active = true;
                oldList.continues = true;
            }
            case "pnlvl" -> {
                oldList.active = true;
                oldList.level = Math.clamp(value - 1L, 0, 8);
            }
            case "pndec" -> oldList.format = ListNumberFormat.DECIMAL;
            case "pnucrm" -> oldList.format = ListNumberFormat.UPPER_ROMAN;
            case "pnlcrm" -> oldList.format = ListNumberFormat.LOWER_ROMAN;
            case "pnucltr" -> oldList.format = ListNumberFormat.UPPER_LETTER;
            case "pnlcltr" -> oldList.format = ListNumberFormat.LOWER_LETTER;
            case "pnstart" -> oldList.start = Math.max(1, value);
            default -> { }
        }
    }

    /** The words that open a destination; true when the word was one. */
    private boolean destinations(String word) {
        Destination current = state.destination;
        switch (word) {
            case "fonttbl" -> {
                open(Destination.FONT_TABLE);
                fontCodePage = 0;
            }
            case "colortbl" -> open(Destination.COLOR_TABLE);
            case "stylesheet" -> open(Destination.STYLE_SHEET);
            case "info" -> open(Destination.INFO);
            case "title", "subject", "author", "keywords" -> {
                if (current != Destination.INFO) {
                    return false;
                }
                open(Destination.INFO_TEXT);
                state.key = word;
            }
            case "creatim" -> {
                if (current != Destination.INFO) {
                    return false;
                }
                Arrays.fill(time, 0);
                open(Destination.CREATION_TIME);
            }
            case "userprops" -> open(Destination.USER_PROPERTIES);
            case "propname" -> open(Destination.PROPERTY_NAME);
            case "staticval" -> open(Destination.PROPERTY_VALUE);
            case "docvar", "revtbl" -> {
                open(Destination.PARTS);
                state.key = word;
                state.parts = new ArrayList<>();
            }
            case "listtable" -> open(Destination.LIST_TABLE);
            case "list" -> {
                if (current != Destination.LIST_TABLE) {
                    return false;
                }
                list = new ListEntry();
                open(Destination.LIST);
            }
            case "listlevel" -> {
                if (list == null) {
                    return false;
                }
                level = new LevelEntry();
                open(Destination.LIST_LEVEL);
            }
            case "leveltext" -> {
                if (level == null) {
                    return false;
                }
                open(Destination.LEVEL_TEXT);
            }
            case "listoverridetable" -> open(Destination.LIST_OVERRIDE_TABLE);
            case "listoverride" -> {
                overrideList = 0;
                overrideNumber = 0;
                open(Destination.LIST_OVERRIDE);
            }
            case "defchp" -> open(Destination.DEFAULT_CHARACTER);
            case "field" -> {
                if (current == Destination.BODY) {
                    flushRun(state.context);
                    open(Destination.FIELD_GROUP);
                    state.field = new FieldBuilder(state.context);
                }
            }
            case "fldinst" -> {
                if (state.field != null && current == Destination.FIELD_GROUP) {
                    state.destination = Destination.FIELD_INSTRUCTION;
                    state.text = state.field.instruction;
                } else if (current != Destination.FIELD_INSTRUCTION) {
                    state.destination = Destination.SKIP;
                }
            }
            case "fldrslt" -> {
                if (current == Destination.FIELD_GROUP) {
                    state.destination = Destination.BODY;
                } else if (current != Destination.FIELD_INSTRUCTION) {
                    state.destination = Destination.SKIP;
                }
            }
            case "pict" -> {
                if (current == Destination.BODY || current == Destination.SHAPE_INSTANCE) {
                    open(Destination.PICTURE);
                    state.picture = new PictureBuilder();
                } else {
                    state.destination = Destination.SKIP;
                }
            }
            case "shppict", "result", "ud" -> state.ignoreText = false;
            case "upr" -> state.ignoreText = true;
            case "object" -> warn("RTF: an embedded object is read as its picture.");
            case "shp" -> {
                // Finished in finishShape: a text box becomes a DrawingShape, a picture stays in line.
                state.shape = new ShapeBuilder();
                state.shapeOwner = true;
                state.opened = true;
            }
            case "sn", "sv" -> {
                if (state.shape == null) {
                    return false;
                }
                open(word.equals("sn") ? Destination.SHAPE_NAME : Destination.SHAPE_VALUE);
            }
            case "shpinst" -> state.destination = Destination.SHAPE_INSTANCE;
            case "nesttableprops" -> state.destination = Destination.NEST_TABLE_PROPERTIES;
            case "bkmkstart" -> open(Destination.BOOKMARK_START);
            case "bkmkend" -> open(Destination.BOOKMARK_END);
            case "xe" -> {
                if (current != Destination.BODY) {
                    return false;
                }
                open(Destination.INDEX_ENTRY);
            }
            case "atnid" -> open(Destination.ANNOTATION_ID);
            case "atnauthor" -> open(Destination.ANNOTATION_AUTHOR);
            case "atrfstart" -> open(Destination.RANGE_START);
            case "atrfend" -> open(Destination.RANGE_END);
            case "annotation" -> {
                if (current == Destination.BODY) {
                    open(Destination.ANNOTATION);
                    state.annotation = new Annotation(annotationInitials, annotationAuthor);
                    annotationInitials = null;
                    annotationAuthor = null;
                } else {
                    state.destination = Destination.SKIP;
                }
            }
            case "atnref" -> {
                if (state.annotation == null) {
                    return false;
                }
                open(Destination.ANNOTATION_REFERENCE);
            }
            case "atndate" -> {
                if (state.annotation == null) {
                    return false;
                }
                open(Destination.ANNOTATION_DATE);
            }
            case "footnote" -> openContext(ContextKind.NOTE, null);
            case "header", "headerr", "headerl", "headerf", "footer", "footerr", "footerl", "footerf" -> openContext(ContextKind.BAND, word);
            case "pn" -> {
                state.destination = Destination.OLD_LIST;
                oldList.active = true;
            }
            case "pntext", "listtext", "pntxta", "pntxtb", "nonshppict", "shprslt", "nonesttables", "tc", "txe", "rxe", "template", "filetbl", "ftnsep", "ftnsepc", "ftncn",
                    "aftnsep", "aftnsepc", "aftncn", "objdata", "objclass", "objname", "datafield", "defpap", "levelnumbers", "listname", "operator", "comment", "doccomm",
                    "company", "manager", "category", "hlinkbase", "revtim", "printim", "buptim", "private", "atnparent", "atntime", "atnicn", "mmathPr", "generator" ->
                    state.destination = Destination.SKIP;
            case "shptxt" -> {
                if (state.shape != null && state.shape.content == null && state.destination == Destination.SHAPE_INSTANCE) {
                    openTextBox();
                } else {
                    warn("RTF: a text box is left out.");
                    state.destination = Destination.SKIP;
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void open(Destination destination) {
        state.destination = destination;
        state.opened = true;
        state.text = new StringBuilder();
    }

    private boolean headerWord(String word, int value) {
        Destination current = state.destination;
        switch (word) {
            case "f" -> {
                if (current != Destination.FONT_TABLE) {
                    return false;
                }
                fontId = value;
            }
            case "fcharset" -> {
                if (current != Destination.FONT_TABLE) {
                    return false;
                }
                fontCodePage = Charsets.codePage(value);
            }
            case "cpg" -> {
                if (current != Destination.FONT_TABLE) {
                    return false;
                }
                fontCodePage = value;
            }
            case "s" -> {
                if (current != Destination.STYLE_SHEET) {
                    return false;
                }
                styleNumber = value;
                styleIsParagraph = true;
            }
            case "cs", "ds", "ts" -> {
                if (current != Destination.STYLE_SHEET) {
                    return false;
                }
                styleIsParagraph = false;
            }
            case "ansicpg" -> codePage = value > 0 ? value : 1252;
            case "mac" -> codePage = 10000;
            case "pc" -> codePage = 437;
            case "pca" -> codePage = 850;
            case "deff" -> defaultFont = value;
            case "deflang" -> language = value;
            case "facingp" -> facing = true;
            case "htmautsp" -> htmlAutoSpacing = true;
            case "paperw" -> page.width = section.width = value;
            case "paperh" -> page.height = section.height = value;
            case "margl" -> page.left = section.left = value;
            case "margr" -> page.right = section.right = value;
            case "margt" -> page.top = section.top = value;
            case "margb" -> page.bottom = section.bottom = value;
            case "landscape" -> page.landscape = section.landscape = true;
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean characterWord(String word, int value, boolean on) {
        if (word.equals("f") && state.destination == Destination.FONT_TABLE) {
            return false;
        }
        CharFormat format = word.equals("plain") ? CharFormat.PLAIN.copy() : state.character.copy();
        switch (word) {
            case "plain" -> { }
            case "b" -> format.bold = on;
            case "i" -> format.italic = on;
            case "ul", "ulw", "ulth", "ulhair" -> format.underline = on ? TextUnderlineStyle.SINGLE : TextUnderlineStyle.NONE;
            case "uldb" -> format.underline = TextUnderlineStyle.DOUBLE;
            case "uld", "ulthd" -> format.underline = TextUnderlineStyle.DOTTED;
            case "uldash", "ulthdash", "uldashd", "uldashdd", "ulldash" -> format.underline = TextUnderlineStyle.DASHED;
            case "ulwave", "ululdbwave", "ulhwave" -> format.underline = TextUnderlineStyle.WAVE;
            case "ulnone" -> format.underline = TextUnderlineStyle.NONE;
            case "ulc" -> format.underlineColor = value;
            case "strike" -> format.strike = on ? TextStrikethrough.SINGLE : TextStrikethrough.NONE;
            case "striked" -> format.strike = on ? TextStrikethrough.DOUBLE : TextStrikethrough.NONE;
            case "super" -> format.baseline = on ? TextBaseline.SUPERSCRIPT : TextBaseline.NORMAL;
            case "sub" -> format.baseline = on ? TextBaseline.SUBSCRIPT : TextBaseline.NORMAL;
            case "nosupersub" -> format.baseline = TextBaseline.NORMAL;
            case "up" -> format.position = value;
            case "dn" -> format.position = -value;
            case "caps" -> format.caps = on;
            case "scaps" -> format.smallCaps = on;
            case "v" -> format.hidden = on;
            case "outl" -> format.effects = flag(format.effects, TextEffects.OUTLINE, on);
            case "shad" -> format.effects = flag(format.effects, TextEffects.SHADOW, on);
            case "embo" -> format.effects = flag(format.effects, TextEffects.EMBOSS, on);
            case "impr" -> format.effects = flag(format.effects, TextEffects.ENGRAVE, on);
            case "cf" -> format.color = value;
            case "cb", "chcbpat" -> format.background = value;
            case "highlight" -> format.highlight = value;
            case "f" -> format.font = value;
            case "fs" -> format.size = Math.clamp(value, 0, 3276);
            case "expndtw" -> format.spacing = value;
            case "expnd" -> format.spacing = value * 5;
            case "charscalex" -> format.scale = value == 100 ? 0 : Math.clamp(value, 1, 600);
            case "kerning" -> format.kerning = value;
            case "chbrdr" -> {
                borderTarget = BorderTarget.CHARACTER;
                border = new Border(BorderStyle.SINGLE, 0, 0);
                format.border = border;
            }
            case "revised" -> format.revised = on;
            case "deleted" -> format.deleted = on;
            case "revauth" -> format.revisionAuthor = value;
            case "revauthdel" -> format.deletionAuthor = value;
            case "revdttm" -> format.revisionDate = value;
            case "revdttmdel" -> format.deletionDate = value;
            default -> {
                return false;
            }
        }
        state.character = format;
        return true;
    }

    private boolean startBorder(BorderTarget target) {
        borderTarget = target;
        border = Border.EMPTY;
        return true;
    }

    private boolean paragraphWord(String word, int value) {
        ParaFormat format = word.equals("pard") ? new ParaFormat() : state.para.copy();
        switch (word) {
            case "pard" -> {
                oldList = new OldList();
                tabAlignment = TabStopAlignment.LEFT;
                tabLeader = TabStopLeader.NONE;
            }
            case "ql" -> format.alignment = TextAlignment.LEFT;
            case "qc" -> format.alignment = TextAlignment.CENTER;
            case "qr" -> format.alignment = TextAlignment.RIGHT;
            case "qj", "qd" -> format.alignment = TextAlignment.JUSTIFY;
            case "li", "lin" -> format.left = value;
            case "ri", "rin" -> format.right = value;
            case "fi" -> format.first = value;
            case "sb" -> format.before = value;
            case "sa" -> format.after = value;
            case "sl" -> format.line = value;
            case "slmult" -> format.lineMultiple = value != 0;
            case "keepn" -> format.keepNext = true;
            case "keep" -> format.keep = true;
            case "pagebb" -> format.pageBreakBefore = true;
            case "widctlpar" -> format.widows = true;
            case "nowidctlpar" -> format.widows = false;
            case "rtlpar" -> format.rightToLeft = true;
            case "ltrpar" -> format.rightToLeft = false;
            case "intbl" -> format.inTable = true;
            case "itap" -> {
                format.depth = Math.clamp(value, 0, MAX_TABLE_DEPTH);
                format.inTable |= value > 0;
            }
            case "ls" -> format.list = value;
            case "ilvl" -> format.level = Math.clamp(value, 0, 8);
            case "outlinelevel" -> format.outline = Math.clamp(value, 0, 9) + 1;
            case "s" -> format.style = value;
            case "cbpat" -> format.background = value;
            case "tqc" -> tabAlignment = TabStopAlignment.CENTER;
            case "tqr" -> tabAlignment = TabStopAlignment.RIGHT;
            case "tqdec" -> tabAlignment = TabStopAlignment.DECIMAL;
            case "tldot" -> tabLeader = TabStopLeader.DOT;
            case "tlhyph" -> tabLeader = TabStopLeader.HYPHEN;
            case "tlul", "tlth" -> tabLeader = TabStopLeader.UNDERSCORE;
            case "tx" -> {
                // Word keeps at most 64 tab stops a paragraph; more would make every \tx copy a long list.
                if (value > 0 && (format.tabs == null || format.tabs.size() < MAX_TAB_STOPS)) {
                    List<TabStop> tabs = new ArrayList<>(format.tabs != null ? format.tabs : List.of());
                    tabs.add(new TabStop(twips(value), tabAlignment, tabLeader));
                    format.tabs = tabs;
                }
                tabAlignment = TabStopAlignment.LEFT;
                tabLeader = TabStopLeader.NONE;
            }
            case "brdrt" -> startBorder(BorderTarget.TOP);
            case "brdrl" -> startBorder(BorderTarget.LEFT);
            case "brdrb" -> startBorder(BorderTarget.BOTTOM);
            case "brdrr" -> startBorder(BorderTarget.RIGHT);
            case "box" -> startBorder(BorderTarget.BOX);
            default -> {
                return borderWord(word, value);
            }
        }
        state.para = format;
        return true;
    }

    private boolean borderWord(String word, int value) {
        Border old = border != null ? border : Border.EMPTY;
        Border changed = switch (word) {
            case "brdrs", "brdrth", "brdrsh", "brdrhair", "brdrthtnsg", "brdrtnthsg", "brdrengrave", "brdremboss", "brdrtriple" -> new Border(BorderStyle.SINGLE, old.width(), old.color());
            case "brdrdb" -> new Border(BorderStyle.DOUBLE, old.width(), old.color());
            case "brdrdot" -> new Border(BorderStyle.DOTTED, old.width(), old.color());
            case "brdrdash", "brdrdashsm", "brdrdashd", "brdrdashdd" -> new Border(BorderStyle.DASHED, old.width(), old.color());
            case "brdrnone", "brdrnil", "brdrtbl" -> new Border(BorderStyle.NONE, old.width(), old.color());
            case "brdrw" -> new Border(old.style(), value, old.color());
            case "brdrcf" -> new Border(old.style(), old.width(), value);
            default -> null;
        };
        if (changed == null) {
            return false;
        }
        if (borderTarget == null) {
            return true;
        }
        border = changed;
        ParaFormat para = state.para.copy();
        switch (borderTarget) {
            case TOP -> para.top = changed;
            case LEFT -> para.leftBorder = changed;
            case BOTTOM -> para.bottom = changed;
            case RIGHT -> para.rightBorder = changed;
            case BOX -> para.top = para.leftBorder = para.bottom = para.rightBorder = changed;
            case CHARACTER -> {
                CharFormat character = state.character.copy();
                character.border = changed;
                state.character = character;
            }
            case CELL_TOP -> cell.top = changed;
            case CELL_LEFT -> cell.left = changed;
            case CELL_BOTTOM -> cell.bottom = changed;
            case CELL_RIGHT -> cell.right = changed;
        }
        state.para = para;
        return true;
    }

    /** The place and wrapping of a shape ({@code \shpinst}), in twips. */
    private boolean shapeWord(String word, int value) {
        ShapeBuilder shape = state.shape;
        if (state.destination != Destination.SHAPE_INSTANCE || shape == null) {
            return false;
        }
        switch (word) {
            case "shpleft" -> shape.left = value;
            case "shptop" -> shape.top = value;
            case "shpright" -> shape.right = value;
            case "shpbottom" -> shape.bottom = value;
            case "shpwr" -> shape.wrap = value;
            case "shpfblwtxt" -> shape.behind = value != 0;
            case "shpbxpage" -> shape.horizontal = HorizontalAnchor.PAGE;
            case "shpbxmargin" -> shape.horizontal = HorizontalAnchor.MARGIN;
            case "shpbxcolumn" -> shape.horizontal = HorizontalAnchor.COLUMN;
            case "shpbypage" -> shape.vertical = VerticalAnchor.PAGE;
            case "shpbymargin" -> shape.vertical = VerticalAnchor.MARGIN;
            case "shpbypara" -> shape.vertical = VerticalAnchor.PARAGRAPH;
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean picture(String word, int value) {
        PictureBuilder picture = state.picture;
        if (state.destination != Destination.PICTURE || picture == null) {
            return false;
        }
        switch (word) {
            case "pngblip", "jpegblip", "emfblip", "wmetafile", "macpict", "pmmetafile", "dibitmap", "wbitmap" -> {
                picture.kind = word.equals("pngblip") ? ImageMediaType.PNG : word.equals("jpegblip") ? ImageMediaType.JPEG : null;
                picture.metafile = word.equals("emfblip") || word.equals("wmetafile");
            }
            case "picwgoal" -> picture.width = value;
            case "pichgoal" -> picture.height = value;
            case "picscalex" -> picture.scaleX = value;
            case "picscaley" -> picture.scaleY = value;
            default -> {
                return false;
            }
        }
        return true;
    }

    private RowDefinition row() {
        if (row == null) {
            row = new RowDefinition();
            state.context.rows.put(1, row);
        }
        return row;
    }

    private boolean tableWord(String word, int value) {
        switch (word) {
            case "trowd" -> {
                row = new RowDefinition();
                state.context.rows.put(state.destination == Destination.NEST_TABLE_PROPERTIES ? Math.max(2, state.para.depth) : 1, row);
                cell = new CellDefinition();
            }
            case "cellx" -> {
                if (row().cells.size() < MAX_CELLS_PER_ROW) {
                    cell.edge = value;
                    row.cells.add(cell);
                    cell = new CellDefinition();
                }
            }
            case "trleft" -> row().left = value;
            case "trgaph" -> row().gap = value;
            case "trhdr" -> row().header = true;
            case "trkeep" -> row().keep = true;
            case "trrh" -> row().height = value;
            case "clvmgf" -> cell.verticalFirst = true;
            case "clvmrg" -> cell.verticalContinue = true;
            case "clmgf" -> { }
            case "clmrg" -> cell.horizontalContinue = true;
            case "clcbpat" -> cell.background = value;
            case "clvertalt" -> cell.alignment = TableCellVerticalAlignment.TOP;
            case "clvertalc" -> cell.alignment = TableCellVerticalAlignment.CENTER;
            case "clvertalb" -> cell.alignment = TableCellVerticalAlignment.BOTTOM;
            case "clbrdrt" -> cell.hasBorders = startBorder(BorderTarget.CELL_TOP);
            case "clbrdrl" -> cell.hasBorders = startBorder(BorderTarget.CELL_LEFT);
            case "clbrdrb" -> cell.hasBorders = startBorder(BorderTarget.CELL_BOTTOM);
            case "clbrdrr" -> cell.hasBorders = startBorder(BorderTarget.CELL_RIGHT);
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean sectionWord(String word, int value) {
        switch (word) {
            case "sectd" -> section = page.copy();
            case "sbknone" -> section.start = SectionStartType.CONTINUOUS;
            case "sbkpage", "sbkcol" -> section.start = SectionStartType.NEXT_PAGE;
            case "sbkodd" -> section.start = SectionStartType.ODD_PAGE;
            case "sbkeven" -> section.start = SectionStartType.EVEN_PAGE;
            case "pgwsxn" -> section.width = value;
            case "pghsxn" -> section.height = value;
            case "marglsxn" -> section.left = value;
            case "margrsxn" -> section.right = value;
            case "margtsxn" -> section.top = value;
            case "margbsxn" -> section.bottom = value;
            case "headery" -> section.headerDistance = value;
            case "footery" -> section.footerDistance = value;
            case "lndscpsxn" -> section.landscape = true;
            case "pgnrestart" -> section.pageRestart = true;
            case "pgnstarts" -> section.pageStart = value;
            case "pgndec" -> section.pageFormat = null;
            case "pgnlcrm" -> section.pageFormat = ListNumberFormat.LOWER_ROMAN;
            case "pgnucrm" -> section.pageFormat = ListNumberFormat.UPPER_ROMAN;
            case "pgnlcltr" -> section.pageFormat = ListNumberFormat.LOWER_LETTER;
            case "pgnucltr" -> section.pageFormat = ListNumberFormat.UPPER_LETTER;
            case "cols" -> section.columns = value;
            case "linemod" -> section.lineCountBy = value;
            case "linex" -> section.lineDistance = value;
            case "linestarts" -> section.lineStart = value;
            case "linerestart" -> section.lineRestart = LineNumberRestart.NEW_SECTION;
            case "lineppage" -> section.lineRestart = LineNumberRestart.NEW_PAGE;
            case "linecont" -> section.lineRestart = LineNumberRestart.CONTINUOUS;
            case "titlepg" -> section.titlePage = true;
            default -> {
                return false;
            }
        }
        return true;
    }

    // ---- text ----

    private void text(String text) {
        // Bytes still waiting to be decoded come first (flushBytes empties the buffer before it calls back).
        flushBytes();
        if (state.ignoreText) {
            return;
        }
        switch (state.destination) {
            case BODY -> bodyText(text);
            case FONT_TABLE -> {
                for (int i = 0; i < text.length(); i++) {
                    if (text.charAt(i) == ';') {
                        addFont(state.text.toString());
                        state.text.setLength(0);
                    } else {
                        state.text.append(text.charAt(i));
                    }
                }
            }
            case COLOR_TABLE -> {
                for (int i = 0; i < text.length(); i++) {
                    if (text.charAt(i) == ';') {
                        colors.add(colorSet ? new Color(Math.clamp(red, 0, 255), Math.clamp(green, 0, 255), Math.clamp(blue, 0, 255)) : null);
                        red = green = blue = 0;
                        colorSet = false;
                    }
                }
            }
            case ANNOTATION -> state.annotation.paragraphs.getLast().append(text);
            case PICTURE -> {
                byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
                state.picture.addHex(bytes, 0, bytes.length);
            }
            case STYLE_SHEET, INFO_TEXT, PROPERTY_NAME, PROPERTY_VALUE, PART, LEVEL_TEXT, FIELD_INSTRUCTION, BOOKMARK_START, BOOKMARK_END, INDEX_ENTRY, ANNOTATION_ID,
                    ANNOTATION_AUTHOR, ANNOTATION_REFERENCE, ANNOTATION_DATE, RANGE_START, RANGE_END, SHAPE_NAME, SHAPE_VALUE -> {
                if (state.text != null && state.text.length() < ReaderGuard.maxTextLength()) {
                    state.text.append(text);
                }
            }
            default -> { }
        }
    }

    private void bodyText(String text) {
        Context context = state.context;
        textLength += text.length();
        if (textLength > ReaderGuard.maxTextLength()) {
            throw new DocumentValidationException("RTF: the text is too long.", "input");
        }
        if (!context.run.isEmpty() && !state.character.sameAs(context.runFormat)) {
            flushRun(context);
        }
        context.runFormat = state.character;
        context.run.append(text);
    }

    private void flushRun(Context context) {
        flushBytes();
        if (context.run.isEmpty()) {
            return;
        }
        CharFormat format = context.runFormat;
        Revision revision = format.deleted ? new Revision(2, format.deletionAuthor, format.deletionDate)
                : format.revised ? new Revision(1, format.revisionAuthor, format.revisionDate) : new Revision(0, 0, 0);
        if (context.revision == null || !context.revision.key().equals(revision)) {
            closeRevision(context);
            if (revision.kind() != 0) {
                String author = revision.author() >= 0 && revision.author() < authors.size() && !authors.get(revision.author()).isEmpty() ? authors.get(revision.author()) : "Unknown";
                int id = nextRevision++;
                context.inlines.add(new TrackedChange(id, revision.kind() == 2 ? TrackedChangeKind.DELETION : TrackedChangeKind.INSERTION, author)
                        .withDate(revision.date() != 0 ? dttm(revision.date()) : null));
                context.revision = new OpenRevision(revision, id);
            }
        }
        String text = clean(context.run);
        context.run.setLength(0);
        if (!text.isEmpty()) {
            context.inlines.add(run(text, format, true));
        }
    }

    private static void closeRevision(Context context) {
        if (context.revision != null) {
            context.inlines.add(new TrackedChangeEnd(context.revision.id()));
            context.revision = null;
        }
    }

    /** The text without control characters (a tab and a line break stay) and with lone surrogates replaced. */
    private static String clean(StringBuilder text) {
        StringBuilder output = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (Character.isHighSurrogate(character) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                output.append(character).append(text.charAt(++i));
            } else if (Character.isSurrogate(character)) {
                output.append('\uFFFD');
            } else if (character >= ' ' || character == '\t' || character == '\n') {
                output.append(character);
            }
        }
        return output.toString();
    }

    /** The value when it is not the base's, else null: what a run or paragraph states of its own. */
    private static <T> T own(T value, T base) {
        return value.equals(base) ? null : value;
    }

    private TextRun run(String text, CharFormat format, boolean relative) {
        int font = format.font < 0 ? defaultFont : format.font;
        String family = fonts.containsKey(font) ? fonts.get(font).name() : null;
        int size = format.size == 0 ? defaultSize : format.size;
        Color color = colorAt(format.color);
        TextRun run = new TextRun(text).withUnderlineColor(format.underline != TextUnderlineStyle.NONE ? colorAt(format.underlineColor) : null);

        // In a paragraph of a named style, the run carries only what differs from the style's own run formatting, and
        // that even where it is the default (not bold in a bold heading), so the text is not given the style's.
        StyleFormat named = relative && state.destination != Destination.STYLE_SHEET ? styleFormatOf(state.para.style) : null;
        CharFormat base = named != null ? named.character() : CharFormat.PLAIN;
        run = run.withBold(own(format.bold, base.bold)).withItalic(own(format.italic, base.italic)).withUnderlineStyle(own(format.underline, base.underline))
                .withStrikethrough(own(format.strike, base.strike)).withBaseline(own(format.baseline, base.baseline)).withAllCaps(own(format.caps, base.caps))
                .withSmallCaps(own(format.smallCaps, base.smallCaps)).withHidden(own(format.hidden, base.hidden)).withEffects(own(format.effects, base.effects));
        if (named != null) {
            int baseFont = base.font < 0 ? defaultFont : base.font;
            int baseSize = base.size == 0 ? defaultSize : base.size;
            return run.withColor(format.color == base.color ? null : color != null ? color : Color.BLACK)
                    // shortcut: the model has no "no background" or "no highlight", so a run without the style's keeps it.
                    .withBackground(format.background == base.background ? null : colorAt(format.background))
                    .withHighlight(format.highlight == base.highlight ? null : colorAt(format.highlight))
                    .withFontFamily(font == baseFont ? null : family)
                    .withFontSize(size == baseSize ? null : Length.fromPoints(size / 2.0))
                    .withCharacterSpacing(format.spacing == base.spacing ? null : twips(format.spacing))
                    .withHorizontalScaling(format.scale == base.scale ? null : format.scale != 0 ? format.scale : 100.0)
                    .withPosition(format.position == base.position ? null : Length.fromPoints(format.position / 2.0))
                    .withKerning(format.kerning == base.kerning ? null : Length.fromPoints(Math.max(0, format.kerning) / 2.0))
                    .withBorder(Objects.equals(format.border, base.border) ? null
                            : Border.isDrawn(format.border) ? tables.borderOf(format.border) : new ParagraphBorder(BorderStyle.NONE));
        }
        String defaultFamily = fonts.containsKey(defaultFont) ? fonts.get(defaultFont).name() : null;
        return run.withColor(color != null && !color.equals(Color.BLACK) ? color : null).withBackground(colorAt(format.background)).withHighlight(colorAt(format.highlight))
                .withFontFamily(family != null && !family.equals(defaultFamily) ? family : null)
                .withFontSize(size != defaultSize ? Length.fromPoints(size / 2.0) : null)
                .withCharacterSpacing(format.spacing != 0 ? twips(format.spacing) : null)
                .withHorizontalScaling(format.scale != 0 ? (double) format.scale : null)
                .withPosition(format.position != 0 ? Length.fromPoints(format.position / 2.0) : null)
                .withKerning(format.kerning > 0 ? Length.fromPoints(format.kerning / 2.0) : null)
                .withBorder(tables.borderOf(format.border));
    }

    private Color colorAt(int index) {
        return index > 0 && index < colors.size() ? colors.get(index) : null;
    }

    private static TextEffects flag(TextEffects effects, TextEffects flag, boolean on) {
        return new TextEffects(on ? effects.bits() | flag.bits() : effects.bits() & ~flag.bits());
    }

    private void inline(Inline inline) {
        Context context = state.context;
        flushRun(context);
        context.inlines.add(inline);
    }

    private void addFont(String text) {
        String name = NetText.trim(beforeSemicolon(text));
        if (!name.isEmpty()) {
            fonts.put(fontId, new Font(name, fontCodePage));
        }
        fontCodePage = 0;
    }

    // ---- paragraphs ----

    private void endParagraph(Integer depth) {
        endParagraphCore(depth);
        if (openContents != null && openContents.context() == state.context) {
            OpenContents contents = openContents;
            openContents = null;
            groupContents(contents.context(), contents.paragraphs(), contents.instruction());
        }
    }

    /** The last paragraphs, a TOC field's result, become a table of contents with them as its entries. */
    private void groupContents(Context context, int paragraphs, String instruction) {
        if (!context.tables.isEmpty() || !context.blocks.tryGroupParagraphs(paragraphs, entries -> {
            List<Paragraph> kept = entries.stream().filter(entry -> !entry.inlines().isEmpty()).toList();
            return new TableOfContents().withMaxLevel(tocLevels(instruction)).withEntries(kept.isEmpty() ? null : kept);
        })) {
            warn("RTF: a table of contents is read as the text of its entries.");
        }
    }

    private void endParagraphCore(Integer depth) {
        Context context = state.context;
        flushRun(context);
        closeRevision(context);
        List<Inline> inlines = context.inlines;
        context.inlines = new ArrayList<>();
        context.paragraphs++;
        countBlock();
        ParaFormat format = state.para;
        int at = depth != null ? depth : format.inTable ? Math.clamp(format.depth == 0 ? 1 : format.depth, 1, MAX_TABLE_DEPTH) : 0;
        BlockCollector target = align(context, at);
        ParagraphStyle style = namedStyle(format);
        Indent indent = new Indent(format.left, at);
        NumberingDefinition definition = format.list > 0 ? definition(format.list) : null;
        if (definition != null) {
            int index = Math.clamp(format.level, 0, NumberingDefinition.MAX_LEVELS - 1);
            target.addListItem(definition, format.level, new ListItem(new Paragraph(inlines).withStyle(itemStyle(style, format, definition.levels().get(index), index))));
            context.listIndent = indent;
            return;
        }
        ParagraphStyle item = style.withLeftIndent(null).withFirstLineIndent(null);
        if (format.list == 0 && oldList.active && !oldList.continues) {
            target.addListItem(oldListDefinition(), oldList.level, new ListItem(new Paragraph(inlines).withStyle(item)));
            context.listIndent = indent;
            return;
        }
        int heading = inlines.isEmpty() ? 0 : headingOf(format);
        if (heading > 0) {
            // The paragraph keeps the style it names, as the DOCX reader does: its runs state only what differs from that
            // style, so a custom heading style (an outline level on "Chapter Title") keeps its formatting.
            target.add(new Heading(HeadingLevel.of(heading), inlines).withStyle(style));
            context.listIndent = null;
            return;
        }
        TableOfContents contents = contentsOf(inlines);
        if (contents != null) {
            target.add(contents);
            context.listIndent = null;
            return;
        }

        // A further paragraph of a list item lines up with the item's text, without a number of its own.
        if (target.inList() && ((oldList.active && oldList.continues) || indent.equals(context.listIndent)) && format.left != 0) {
            target.addToLastItem(new Paragraph(inlines).withStyle(item));
            return;
        }
        context.listIndent = null;
        target.add(new Paragraph(inlines).withStyle(style));
    }

    /**
     * A numbered paragraph's style: its indent (RTF states the whole of it on the paragraph) as the model keeps it, the
     * left indent as what it adds to the level's and the first-line indent where it differs from the level's
     * ({@link ListIndents}).
     */
    private static ParagraphStyle itemStyle(ParagraphStyle style, ParaFormat format, NumberingLevel level, int index) {
        double added = format.left / 20.0 - ListIndents.left(level, index);
        double first = format.first / 20.0;
        return style.withLeftIndent(Math.abs(added) < 0.01 ? null : Length.fromPoints(added))
                .withFirstLineIndent(Math.abs(first - ListIndents.firstLine(level)) < 0.01 ? null : Length.fromPoints(first));
    }

    /**
     * The style id a paragraph style of the style sheet takes in the model, as Word gives one: "heading 1" to "heading 6"
     * are the heading styles; any other name keeps its letters and digits ("Body Text 2" is BodyText2). Null for Normal
     * (number 0, or a style named so), for a number the style sheet does not have, and for a name with no letter or digit.
     */
    private String styleIdOf(int number) {
        NamedStyle entry = number == 0 ? null : styles.get(number);
        if (entry == null) {
            return null;
        }
        int heading = headingNumber(entry.name());
        if (heading >= 1 && heading <= 6) {
            return Heading.styleNameFor(HeadingLevel.of(heading));
        }
        StringBuilder id = new StringBuilder();
        for (int i = 0; i < entry.name().length(); i++) {
            if (Character.isLetterOrDigit(entry.name().charAt(i))) {
                id.append(entry.name().charAt(i));
            }
        }
        return id.isEmpty() || id.toString().equals("Normal") ? null : id.toString();
    }

    /** The number of a "heading n" style; 0 for another name. */
    private static int headingNumber(String name) {
        return name.regionMatches(true, 0, "heading ", 0, 8) ? number(name.substring(8)) : 0;
    }

    /** A number of digits only; 0 for anything else. */
    private static int number(String digits) {
        return digits.matches("0*[0-9]{1,9}") ? Integer.parseInt(digits) : 0;
    }

    /** The formatting of the paragraph style a number names, when it is one the model names (see {@link #styleIdOf}). */
    private StyleFormat styleFormatOf(int number) {
        return styleIdOf(number) != null ? styleFormats.get(number) : null;
    }

    /**
     * A paragraph's style: the paragraph style of the style sheet it names, and as its own formatting only what differs
     * from that style. A value that differs is written even where it is the default (left alignment, no indent), so it is
     * not taken from the style.
     */
    private ParagraphStyle namedStyle(ParaFormat format) {
        ParagraphStyle style = style(format);
        StyleFormat named = styleFormatOf(format.style);
        if (named == null) {
            return style;
        }
        ParaFormat base = named.para();
        boolean sameBorders = Objects.equals(format.top, base.top) && Objects.equals(format.leftBorder, base.leftBorder)
                && Objects.equals(format.bottom, base.bottom) && Objects.equals(format.rightBorder, base.rightBorder);
        List<TabStop> tabs = format.tabs != null ? format.tabs : List.of();
        return style.withStyleName(styleIdOf(format.style))
                .withAlignment(own(format.alignment, base.alignment))
                .withLeftIndent(format.left == base.left ? null : twips(format.left))
                .withRightIndent(format.right == base.right ? null : twips(format.right))
                .withFirstLineIndent(format.first == base.first ? null : twips(format.first))
                .withSpaceBefore(format.before == base.before ? null : twips(Math.max(0, format.before)))
                .withSpaceAfter(format.after == base.after ? null : twips(Math.max(0, format.after)))
                .withLineSpacing(format.line == base.line && format.lineMultiple == base.lineMultiple ? null : style.lineSpacing() != null ? style.lineSpacing() : LineSpacing.multiple(1))
                .withKeepWithNext(own(format.keepNext, base.keepNext))
                .withKeepTogether(own(format.keep, base.keep))
                .withPageBreakBefore(own(format.pageBreakBefore, base.pageBreakBefore))
                .withWidowControl(Objects.equals(format.widows, base.widows) ? null : !Boolean.FALSE.equals(format.widows))
                .withTabStops(tabs.equals(base.tabs != null ? base.tabs : List.of()) ? null : tabs)
                .withBorders(sameBorders ? null : style.borders() != null ? style.borders() : ParagraphBorders.NONE)
                // shortcut: the model has no "no background", so a paragraph without the style's background keeps it.
                .withBackground(format.background == base.background ? null : colorAt(format.background))
                .withRightToLeft(own(format.rightToLeft, base.rightToLeft));
    }

    /** The paragraph styles of the style sheet the model names, each with its whole formatting (Normal stays the default). */
    private List<ParagraphStyle> styleSheetStyles() {
        List<ParagraphStyle> named = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (int number : styles.keySet()) {
            String id = styleIdOf(number);
            if (id == null || !ids.add(id)) {
                continue;
            }
            StyleFormat formats = styleFormats.get(number);
            TextRun run = run("", formats.character(), false);
            named.add(style(formats.para()).withStyleName(id).withBold(run.bold()).withItalic(run.italic()).withUnderlineStyle(run.underlineStyle()).withStrikethrough(run.strikethrough())
                    .withAllCaps(run.allCaps()).withSmallCaps(run.smallCaps()).withHidden(run.hidden()).withTextColor(run.color()).withFontFamily(run.fontFamily())
                    .withFontSize(run.fontSize()).withCharacterSpacing(run.characterSpacing()));
        }
        return named;
    }

    /** The heading level of a paragraph; 0 for none. */
    private int headingOf(ParaFormat format) {
        int outline = format.outline;
        NamedStyle style = outline == 0 ? styles.get(format.style) : null;
        if (style != null) {
            outline = style.outline() != 0 ? style.outline() : headingNumber(style.name());
        }
        return outline >= 1 && outline <= 6 ? outline : 0;
    }

    private static Length lengthOrNull(int twips) {
        return twips != 0 ? twips(twips) : null;
    }

    private ParagraphStyle style(ParaFormat format) {
        ParagraphBorders borders = null;
        if (Border.isDrawn(format.top) || Border.isDrawn(format.leftBorder) || Border.isDrawn(format.bottom) || Border.isDrawn(format.rightBorder)) {
            borders = new ParagraphBorders().withTop(tables.borderOf(format.top)).withLeft(tables.borderOf(format.leftBorder))
                    .withBottom(tables.borderOf(format.bottom)).withRight(tables.borderOf(format.rightBorder));
        }
        LineSpacing spacing = format.line == 0 ? null : format.line < 0 ? LineSpacing.exactly(twips(-format.line))
                : format.lineMultiple ? LineSpacing.multiple(format.line / 240.0) : LineSpacing.atLeast(twips(format.line));
        return ParagraphStyle.DEFAULT.withAlignment(format.alignment == TextAlignment.LEFT ? null : format.alignment)
                .withLeftIndent(lengthOrNull(format.left)).withRightIndent(lengthOrNull(format.right)).withFirstLineIndent(lengthOrNull(format.first))
                .withSpaceBefore(lengthOrNull(Math.max(0, format.before))).withSpaceAfter(twips(Math.max(0, format.after))).withLineSpacing(spacing)
                .withKeepWithNext(format.keepNext ? true : null).withKeepTogether(format.keep ? true : null).withPageBreakBefore(format.pageBreakBefore ? true : null)
                .withWidowControl(Boolean.FALSE.equals(format.widows) ? false : null).withTabStops(format.tabs).withBorders(borders)
                .withBackground(colorAt(format.background)).withRightToLeft(format.rightToLeft ? true : null);
    }

    private static TableOfContents contentsOf(List<Inline> inlines) {
        List<Inline> content = inlines.stream().filter(inline -> !(inline instanceof TextRun run && run.text().isEmpty()) && !(inline instanceof Bookmark) && !(inline instanceof BookmarkEnd)).toList();
        return content.size() == 1 && content.get(0) instanceof Field field && isContents(NetText.trim(field.instruction()))
                ? new TableOfContents().withMaxLevel(tocLevels(field.instruction())) : null;
    }

    private static boolean isContents(String instruction) {
        return instruction.regionMatches(true, 0, "TOC", 0, 3);
    }

    /** The deepest level of a TOC field code's {@code \o "1-3"} switch (1–6), or 3. */
    private static int tocLevels(String instruction) {
        List<String> words = fieldWords(instruction);
        int index = words.indexOf("\\o");
        String[] range = index >= 0 && index + 1 < words.size() ? words.get(index + 1).split("-", -1) : new String[0];
        return range.length == 2 && range[1].matches("0*[0-9]{1,9}") ? Math.clamp(number(range[1]), 1, 6) : 3;
    }

    private void pageBreak(Block block) {
        if (state.destination != Destination.BODY || state.context.kind != ContextKind.BODY || state.para.inTable) {
            return;
        }
        Context context = state.context;
        flushRun(context);
        if (!context.inlines.isEmpty()) {
            // The text before the break is a paragraph of its own; the rest keeps its formatting.
            endParagraph(null);
        }
        countBlock();
        align(context, 0).add(block);
        context.listIndent = null;
    }

    private void countBlock() {
        if (++blocks > ResourceLimits.DEFAULT.maxBlocks()) {
            throw new DocumentValidationException("RTF: the document has too many paragraphs.", "input");
        }
    }

    // ---- lists ----

    private NumberingDefinition definition(int number) {
        int id = overrides.getOrDefault(number, number);
        ListEntry entry = lists.get(id);
        if (entry == null) {
            warn("RTF: a list paragraph refers to a list that is not defined; it is read as a paragraph.");
            return null;
        }
        String name = "list" + (id < 0 ? "m" + -(long) id : id);
        NumberingDefinition known = definitions.get(name);
        if (known != null) {
            return known;
        }
        List<NumberingLevel> levels = new ArrayList<>();
        for (int index = 0; index < Math.min(entry.levels.size(), NumberingDefinition.MAX_LEVELS); index++) {
            levels.add(level(entry.levels.get(index), index));
        }
        if (levels.isEmpty()) {
            levels.add(new NumberingLevel().withKind(ListKind.BULLET));
        }
        NumberingDefinition definition = new NumberingDefinition(name, levels);
        definitions.put(name, definition);
        return definition;
    }

    private NumberingLevel level(LevelEntry level, int index) {
        boolean bullet = level.format == 23 || level.format == 255 || level.text.chars().noneMatch(character -> character < '\t');
        String text = levelText(level.text);
        Font font = fonts.get(level.font < 0 ? defaultFont : level.font);
        return new NumberingLevel().withKind(bullet ? ListKind.BULLET : ListKind.NUMBER)
                .withFormat(switch (level.format) {
                    case 1 -> ListNumberFormat.UPPER_ROMAN;
                    case 2 -> ListNumberFormat.LOWER_ROMAN;
                    case 3 -> ListNumberFormat.UPPER_LETTER;
                    case 4 -> ListNumberFormat.LOWER_LETTER;
                    case 22 -> ListNumberFormat.DECIMAL_ZERO;
                    default -> ListNumberFormat.DECIMAL;
                })
                // \leveltext: the marker's text, its numbers as \'00 to \'08 (the model's %1 to %9); a bullet in its font.
                .withLabel(bullet ? ListNumbers.bulletOrNull(text, font != null ? font.name() : null, index) : ListNumbers.patternOrNull(text, index))
                .withLegalNumbering(!bullet && level.legal)
                .withStart(Math.max(1, level.start))
                .withSuffix(level.old ? (level.oldIndent > 0 ? ListSuffix.TAB : level.oldSpace > 0 ? ListSuffix.SPACE : ListSuffix.NOTHING)
                        : level.follow == 1 ? ListSuffix.SPACE : level.follow == 2 ? ListSuffix.NOTHING : ListSuffix.TAB)
                .withLeftIndent(level.left != null ? twips(level.left) : null)
                .withFirstLineIndent(level.first != null ? twips(level.first) : null)
                .withNumberBold(level.bold)
                .withNumberColor(colorAt(level.color));
    }

    /**
     * The marker text of a \leveltext as the model writes it: the first character is the length, then the text in
     * which the characters 0 to 8 stand for the numbers of levels 1 to 9 (%1 to %9); the closing ; is not part of it.
     */
    private static String levelText(String text) {
        if (text.length() < 2) {
            return "";
        }
        StringBuilder pattern = new StringBuilder();
        for (int i = 1; i <= Math.min(text.charAt(0), text.length() - 1); i++) {
            char character = text.charAt(i);
            if (character < '\t') {
                pattern.append('%').append((char) ('1' + character));
            } else {
                pattern.append(character);
            }
        }
        return pattern.toString();
    }

    private NumberingDefinition oldListDefinition() {
        String name = oldList.bullet ? "pnbullet" : "pn" + oldList.format.name().replace("_", "").toLowerCase(Locale.ROOT) + oldList.start;
        return definitions.computeIfAbsent(name, key -> new NumberingDefinition(key, List.of(oldList.bullet ? new NumberingLevel().withKind(ListKind.BULLET)
                : new NumberingLevel().withKind(ListKind.NUMBER).withFormat(oldList.format).withStart(Math.max(1, oldList.start)))));
    }

    // ---- tables ----

    /** Opens or closes tables until the context is at the depth; returns where a block at that depth goes. */
    private BlockCollector align(Context context, int depth) {
        while (context.tables.size() > depth) {
            TableBlock table = tables.build(context.tables.removeLast());
            if (table != null) {
                (context.tables.isEmpty() ? context.blocks : context.tables.getLast().cell).add(table);
            }
        }
        while (context.tables.size() < depth) {
            tables.countCells(1);
            context.tables.add(new TableBuilder());
        }
        return depth == 0 ? context.blocks : context.tables.get(depth - 1).cell;
    }

    private int tableDepth(boolean nested) {
        return nested ? Math.clamp(state.para.depth, 2, MAX_TABLE_DEPTH) : 1;
    }

    private void endCell(boolean nested) {
        if (state.destination != Destination.BODY) {
            return;
        }
        Context context = state.context;
        flushRun(context);
        int depth = tableDepth(nested);
        if (!context.inlines.isEmpty() || context.tables.size() < depth || context.tables.get(depth - 1).cell.isEmpty()) {
            endParagraph(depth);
        } else {
            align(context, depth);
        }
        context.tables.get(depth - 1).endCell();
        tables.countCells(1);
    }

    private void endRow(boolean nested) {
        if (state.destination != Destination.BODY && state.destination != Destination.NEST_TABLE_PROPERTIES) {
            return;
        }
        Context context = state.context;
        flushRun(context);
        int depth = tableDepth(nested);
        if (!context.inlines.isEmpty()) {
            endCell(nested);
        }
        if (context.tables.size() >= depth) {
            align(context, depth);
            context.tables.get(depth - 1).endRow(context.rows.get(depth));
        }
    }

    // ---- fields ----

    private void finishField(FieldBuilder field) {
        Context context = field.context;
        flushRun(context);
        String instruction = NetText.trim(field.instruction.toString());
        if (context.paragraphs != field.paragraphs || field.start > context.inlines.size()) {
            // A result over several paragraphs: a table of contents holds them as its entries (as Word writes one, the
            // field closes in the last entry, which its paragraph mark ends); any other field stays as its text.
            if (isContents(instruction)) {
                int ended = context.paragraphs - field.paragraphs;
                if (context.kind != ContextKind.BODY || !context.tables.isEmpty()) {
                    warn("RTF: a table of contents is read as the text of its entries.");
                } else if (!context.inlines.isEmpty()) {
                    openContents = new OpenContents(context, ended + 1, instruction);
                } else {
                    groupContents(context, ended, instruction);
                }
            }
            return;
        }
        List<Inline> tail = context.inlines.subList(field.start, context.inlines.size());
        List<Inline> result = new ArrayList<>(tail);
        tail.clear();
        List<Inline> inlines = fieldInlines(instruction, result);
        context.inlines.addAll(inlines);
        if (inlines != result && !(inlines.size() == 1 && inlines.get(0) instanceof Hyperlink)) {
            // A tracked change that starts or ends in the result still starts or ends here.
            result.stream().filter(inline -> inline instanceof TrackedChange || inline instanceof TrackedChangeEnd).forEach(context.inlines::add);
        }
    }

    private List<Inline> fieldInlines(String instruction, List<Inline> result) {
        List<String> words = fieldWords(instruction);
        if (words.isEmpty()) {
            return result;
        }
        String text = result.stream().filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).collect(Collectors.joining());
        String name = words.get(0).toUpperCase(Locale.ROOT);
        try {
            if (name.equals("HYPERLINK")) {
                return link(words, result);
            }
            if (name.equals("PAGE")) {
                return List.of(new PageNumberField());
            }
            if (name.equals("NUMPAGES")) {
                return List.of(new PageCountField());
            }
            if (words.size() == 1 && List.of("DATE", "CREATEDATE", "SAVEDATE").contains(name)) {
                // As the DOCX reader: the date of the reading; a picture switch keeps the field with its result.
                return List.of(new DateField());
            }
            if (words.size() > 1) {
                switch (name) {
                    case "PAGEREF" -> {
                        return List.of(new PageRefField(words.get(1)).withResult(text.isEmpty() ? null : text));
                    }
                    case "DOCPROPERTY" -> {
                        return List.of(new DocPropertyField(words.get(1)));
                    }
                    case "DOCVARIABLE" -> {
                        return List.of(new DocVariableField(words.get(1)));
                    }
                    case "XE" -> {
                        return List.of(indexEntry(words.get(1)));
                    }
                    default -> { }
                }
            }

            // A picture in the result (INCLUDEPICTURE) is what the field shows: it stays.
            return result.stream().anyMatch(InlineImage.class::isInstance) ? result : List.of(new Field(instruction, text));
        } catch (IllegalArgumentException refused) {
            return result;
        }
    }

    private List<Inline> link(List<String> words, List<Inline> result) {
        String url = null;
        String anchor = null;
        for (int i = 1; i < words.size(); i++) {
            String word = words.get(i);
            if (word.equals("\\l") && i + 1 < words.size()) {
                anchor = words.get(++i);
            } else if ((word.equals("\\o") || word.equals("\\t")) && i + 1 < words.size()) {
                i++;
            } else if (!word.startsWith("\\") && url == null) {
                url = word;
            }
        }
        String target = anchor == null ? url : (url != null ? url : "") + "#" + anchor;
        if (target == null || target.isEmpty()) {
            return result;
        }
        if (!ReaderGuard.isAllowedLinkTarget(target)) {
            warn("RTF: a link with a disallowed target is read as its text.");
            return result;
        }
        return List.of(new Hyperlink(target, result));
    }

    /** The words of a field instruction: quoted arguments without their quotes, switches as written. */
    static List<String> fieldWords(String instruction) {
        List<String> words = new ArrayList<>();
        int i = 0;
        while (i < instruction.length()) {
            if (NetChar.isWhiteSpace(instruction.charAt(i))) {
                i++;
                continue;
            }
            StringBuilder word = new StringBuilder();
            if (instruction.charAt(i) == '"') {
                i++;
                while (i < instruction.length() && instruction.charAt(i) != '"') {
                    if (instruction.charAt(i) == '\\' && i + 1 < instruction.length() && "\"\\".indexOf(instruction.charAt(i + 1)) >= 0) {
                        i++;
                    }
                    word.append(instruction.charAt(i++));
                }
                i++;
            } else {
                while (i < instruction.length() && !NetChar.isWhiteSpace(instruction.charAt(i))) {
                    word.append(instruction.charAt(i++));
                }
            }
            words.add(word.toString());
        }
        return words;
    }

    // ---- bookmarks, pictures, notes, bands, comments ----

    private void addBookmark(String name, boolean end) {
        if (name.isEmpty() || state.destination != Destination.BODY) {
            return;
        }
        Context context = state.context;
        flushRun(context);
        if (end && !context.inlines.isEmpty() && context.inlines.getLast() instanceof Bookmark start && start.name().equals(name)) {
            // Start and end together: a point.
            return;
        }
        try {
            context.inlines.add(end ? new BookmarkEnd(name) : new Bookmark(name));
        } catch (IllegalArgumentException refused) {
            warn("RTF: a bookmark with an invalid name is left out.");
        }
    }

    private void addPicture(PictureBuilder picture) {
        if ((picture.kind == null && !picture.metafile) || (state.destination != Destination.BODY && state.destination != Destination.SHAPE_INSTANCE)) {
            warn("RTF: a picture other than PNG, JPEG, EMF or WMF (a bitmap, PICT) is left out.");
            return;
        }
        byte[] bytes = picture.data.toByteArray();
        mediaBytes += bytes.length;
        if (mediaBytes > ReaderGuard.MAX_MEDIA_BYTES_PER_DOCUMENT || bytes.length > ResourceLimits.DEFAULT.maxImageBytes()) {
            throw new DocumentValidationException("RTF: the pictures are too large.", "input");
        }
        ImageMediaType kind = picture.kind;
        if (picture.metafile) {
            // ADR-0053 phase 6: an EMF or WMF becomes SVG, sized as the picture says.
            if (!ImageConversion.isMetafile(bytes)) {
                warn("RTF: a damaged picture is left out.");
                return;
            }
            ImageReading.Picture svg = ImageReading.forReading(bytes, ImageMediaType.PNG, "RTF", "picture", this::warn, media);
            if (svg == null || svg.type() != ImageMediaType.SVG) {
                return;
            }
            bytes = svg.data();
            kind = ImageMediaType.SVG;
        }
        try {
            if (kind != ImageMediaType.SVG) {
                ImageMetadataReader.read(bytes, kind);
            }
            inline(new InlineImage(bytes, kind, size(picture.width, picture.scaleX), size(picture.height, picture.scaleY)));
        } catch (IllegalArgumentException | ImageException | IndexOutOfBoundsException damaged) {
            warn("RTF: a damaged picture is left out.");
        }
    }

    private static Length size(int goal, int scale) {
        return goal > 0 ? Length.fromPoints(goal * (scale > 0 ? scale : 100) / 100.0 / 20.0) : null;
    }

    private void openContext(ContextKind kind, String band) {
        if (state.destination != Destination.BODY || state.context.kind != ContextKind.BODY) {
            // A note in a note or a header in a note is not something Word writes.
            if (state.context.kind != ContextKind.BODY) {
                warn("RTF: a footnote or header inside a footnote or header is left out.");
            }
            state.destination = Destination.SKIP;
            return;
        }
        flushRun(state.context);
        row = null;
        state.context = new Context(kind);
        state.openedContext = state.context;
        state.opened = true;
        state.key = band;
        state.para = ParaFormat.EMPTY;
    }

    /** The text of a text box ({@code \shptxt}): a context of its own, like a note. */
    private void openTextBox() {
        flushRun(state.context);
        row = null;
        state.context = new Context(ContextKind.TEXT_BOX);
        state.openedContext = state.context;
        state.opened = true;
        state.destination = Destination.BODY;
        state.para = ParaFormat.EMPTY;
    }

    /**
     * A text box becomes a floating {@link DrawingShape} before the paragraph it is anchored in, as in DOCX; a shape without
     * text (a picture, a line) stays as before.
     */
    private void finishShape(ShapeBuilder shape) {
        if (shape.content == null) {
            warn("RTF: a floating picture is read in line; shapes and text boxes are left out.");
            return;
        }
        double width = (shape.right - shape.left) / 20.0;
        double height = (shape.bottom - shape.top) / 20.0;
        List<Block> blocks = new ArrayList<>();
        for (Block block : shape.content) {
            if (block instanceof Paragraph || block instanceof Heading || block instanceof FormField) {
                blocks.add(block);
            } else if (block instanceof ListBlock list) {
                list.items().stream().flatMap(item -> item.blocks().stream())
                        .filter(inner -> inner instanceof Paragraph || inner instanceof Heading).forEach(blocks::add);
            } else {
                warn("RTF: a table or picture block in a text box is left out.");
            }
        }
        if (width <= 0 || height <= 0) {
            warn("RTF: a text box without a size is left out.");
            return;
        }
        // Colours are 0x00BBGGRR; a shape is filled white and outlined black unless fFilled or fLine say 0 (Word's defaults).
        Integer filled = shapeNumber(shape, "fFilled");
        Integer line = shapeNumber(shape, "fLine");
        Integer fill = shapeNumber(shape, "fillColor");
        Integer lineColor = shapeNumber(shape, "lineColor");
        Integer lineWidth = shapeNumber(shape, "lineWidth");
        ImageWrap wrap = switch (shape.wrap) {
            case 1 -> ImageWrap.TOP_AND_BOTTOM;
            case 3 -> shape.behind ? ImageWrap.BEHIND : ImageWrap.IN_FRONT;
            case 4, 5 -> ImageWrap.THROUGH;
            default -> ImageWrap.SQUARE;
        };
        ParaFormat format = state.para;
        int level = format.inTable ? Math.clamp(format.depth == 0 ? 1 : format.depth, 1, MAX_TABLE_DEPTH) : 0;
        align(state.context, level).add(new DrawingShape(ShapeKind.TEXT_BOX, Length.fromPoints(width), Length.fromPoints(height),
                blocks.isEmpty() ? List.of(new Paragraph(List.<Inline>of())) : blocks, null)
                .withFill(filled != null && filled == 0 ? null : bgr(fill != null ? fill : 0xFFFFFF))
                .withOutline(line != null && line == 0 ? null : bgr(lineColor != null ? lineColor : 0))
                .withOutlineWidth(Length.fromPoints(lineWidth != null && lineWidth > 0 ? lineWidth / 12700.0 : 0.75))
                // The text insets in EMU; a missing one is Word's default (0.1 in left and right, 0.05 in top and bottom).
                .withTextInsets(new PageMargins(inset(shape, "dyTextTop", 45720), inset(shape, "dxTextRight", 91440),
                        inset(shape, "dyTextBottom", 45720), inset(shape, "dxTextLeft", 91440)))
                .withGrowsWithText(Integer.valueOf(1).equals(shapeNumber(shape, "fFitShapeToText")))
                .withWrap(wrap)
                .withOffsetX(Length.fromPoints(shape.left / 20.0))
                .withOffsetY(Length.fromPoints(shape.top / 20.0))
                .withHorizontalRelativeTo(shape.horizontal)
                .withVerticalRelativeTo(shape.vertical));
    }

    private static Length inset(ShapeBuilder shape, String name, int fallback) {
        Integer emu = shapeNumber(shape, name);
        return Length.fromPoints((emu != null && emu >= 0 && emu <= 51206400 ? emu : fallback) / 12700.0);
    }

    private static Integer shapeNumber(ShapeBuilder shape, String name) {
        try {
            String value = shape.properties.get(name);
            return value == null ? null : Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static Color bgr(int value) {
        return Color.fromRgb(value & 0xFF, (value >> 8) & 0xFF, (value >> 16) & 0xFF);
    }

    private void closeContext(State closing, Context context) {
        row = null;
        align(context, 0);
        List<Block> content = context.blocks.toList();
        if (context.kind == ContextKind.TEXT_BOX) {
            closing.shape.content = content;
            return;
        }
        if (context.kind == ContextKind.NOTE) {
            inline(new Footnote(content.isEmpty() ? List.of(new Paragraph(List.<Inline>of())) : content).withKind(closing.endnote ? NoteKind.ENDNOTE : NoteKind.FOOTNOTE));
            return;
        }
        boolean empty = content.isEmpty() || (content.size() == 1 && content.get(0) instanceof Paragraph paragraph && paragraph.inlines().isEmpty());
        String key = closing.key.equals("headerr") ? "header" : closing.key.equals("footerr") ? "footer" : closing.key;
        bands.put(key, empty ? null : new HeaderFooter(content));
    }

    private void finishAnnotation(Annotation annotation) {
        if (collecting) {
            if (annotation.reference != null) {
                annotations.put(annotation.reference, annotation);
            }
        } else if (annotation.reference == null || !rangeStarts.contains(annotation.reference)) {
            inline(comment(nextComment++, annotation));
        }
    }

    private void commentStart(String reference) {
        rangeStarts.add(reference);
        Annotation annotation = collecting ? null : annotations.get(reference);
        if (annotation != null) {
            int id = nextComment++;
            commentIds.put(reference, id);
            inline(comment(id, annotation));
        }
    }

    private static Comment comment(int id, Annotation annotation) {
        List<String> paragraphs = new ArrayList<>(annotation.paragraphs.stream().map(RtfReader::clean).toList());
        while (paragraphs.size() > 1 && paragraphs.getLast().isEmpty()) {
            paragraphs.removeLast();
        }
        return new Comment(id, annotation.author != null && !annotation.author.isEmpty() ? annotation.author : "Unknown", paragraphs)
                .withInitials(annotation.initials != null && !annotation.initials.isEmpty() ? annotation.initials : null).withDate(annotation.date);
    }

    // ---- sections and the document ----

    /** Ends the body of a section and returns its blocks. */
    private List<Block> endBody() {
        Context context = body;
        flushRun(context);
        if (!context.inlines.isEmpty()) {
            endParagraph(null);
        }
        align(context, 0);
        return context.blocks.toList();
    }

    private void endSection() {
        countBlock();
        sections.add(section(endBody()));
        body = new Context(ContextKind.BODY);
        state.context = body;
        for (State open : stack) {
            if (open.context.kind == ContextKind.BODY) {
                open.context = body;
            }
        }
        bands.clear();
    }

    private Section section(List<Block> content) {
        for (String key : List.of("header", "footer", "headerl", "footerl", "headerf", "footerf")) {
            if (bands.containsKey(key)) {
                inherited.put(key, bands.get(key));
            }
        }
        PageSetup setup = section;
        int width = setup.width > 0 ? setup.width : 12240;
        int height = setup.height > 0 ? setup.height : 15840;
        boolean landscape = setup.landscape || width > height;
        return new Section(content.isEmpty() ? List.<Block>of(new Paragraph(List.<Inline>of())) : content)
                .withPageSize(new PageSize(twips(Math.min(width, height)), twips(Math.max(width, height))))
                .withOrientation(landscape ? PageOrientation.LANDSCAPE : PageOrientation.PORTRAIT)
                .withMargins(new PageMargins(twips(Math.max(0, setup.top)), twips(Math.max(0, setup.right)), twips(Math.max(0, setup.bottom)), twips(Math.max(0, setup.left))))
                .withHeaderDistance(setup.headerDistance > 0 ? twips(setup.headerDistance) : null)
                .withFooterDistance(setup.footerDistance > 0 ? twips(setup.footerDistance) : null)
                .withStartType(setup.start)
                .withPageNumberStart(setup.pageRestart ? Math.max(1, setup.pageStart) : null)
                .withPageNumberFormat(setup.pageFormat)
                .withTextColumns(setup.columns > 1 ? Math.min(setup.columns, 12) : null)
                .withLineNumbering(setup.lineCountBy > 0 ? new LineNumbering().withCountBy(setup.lineCountBy).withStart(Math.max(1, setup.lineStart))
                        .withDistance(setup.lineDistance > 0 ? twips(setup.lineDistance) : Length.fromPoints(12)).withRestart(setup.lineRestart) : null)
                .withHeader(inherited.get("header")).withFooter(inherited.get("footer"))
                .withEvenHeader(facing ? inherited.get("headerl") : null).withEvenFooter(facing ? inherited.get("footerl") : null)
                .withFirstHeader(setup.titlePage ? inherited.get("headerf") : null).withFirstFooter(setup.titlePage ? inherited.get("footerf") : null);
    }

    private String infoOrNull(String key) {
        String value = info.get(key);
        return value != null && !value.isEmpty() ? value : null;
    }

    private ReadResult finish() {
        List<Block> content = endBody();
        if (!content.isEmpty() || sections.isEmpty()) {
            sections.add(section(content));
        }
        String keywords = infoOrNull("keywords");
        List<String> words = keywords == null ? null : Arrays.stream(keywords.split(keywords.indexOf(',') >= 0 || keywords.indexOf(';') >= 0 ? "[,;]" : " "))
                .map(NetText::trim).filter(word -> !word.isEmpty()).toList();
        DocumentMetadata metadata = new DocumentMetadata().withTitle(infoOrNull("title")).withSubject(infoOrNull("subject")).withAuthor(infoOrNull("author")).withKeywords(words)
                .withCreated(created).withLanguage(language > 0 && language != 1024 ? Lcids.name(language) : null)
                .withCustomProperties(properties.isEmpty() ? null : properties).withVariables(variables.isEmpty() ? null : variables);

        // Without \htmautsp Word adds the space after a paragraph and the space before the next.
        DocumentDefaults defaults = new DocumentDefaults().withFontSize(Length.fromPoints(defaultSize / 2.0)).withAddParagraphSpacing(!htmlAutoSpacing);
        Font font = fonts.get(defaultFont);
        if (font != null) {
            defaults = defaults.withFontFamily(font.name());
        }
        PortableDocument document = new PortableDocument(metadata, sections).withDefaults(defaults).withStyles(styleSheetStyles()).withNumbering(new ArrayList<>(definitions.values()));
        return new ReadResult(document, warnings.stream().map(ReadWarning::new).toList());
    }

    private static OffsetDateTime date(int year, int month, int day, int hour, int minute) {
        if (year < 1 || year > 9999 || month < 1 || month > 12 || day < 1 || day > YearMonth.of(year, month).lengthOfMonth() || hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            return null;
        }
        return OffsetDateTime.of(year, month, day, hour, minute, 0, 0, ZoneOffset.UTC);
    }

    /** The packed date and time of Word's binary format (DTTM), as revisions and comments carry it. */
    private static OffsetDateTime dttm(long value) {
        return date((int) (value >> 20 & 511) + 1900, (int) (value >> 16 & 15), (int) (value >> 11 & 31), (int) (value >> 6 & 31), (int) (value & 63));
    }

    private static Length twips(int twips) {
        return Length.fromPoints(twips / 20.0);
    }

    private void warn(String message) {
        if (!collecting) {
            warnings.add(message);
        }
    }
}
