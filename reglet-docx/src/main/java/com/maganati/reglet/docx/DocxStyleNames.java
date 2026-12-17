package com.maganati.reglet.docx;

import com.maganati.reglet.PortableDocument;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Word style id and display name of a model style name. Most names come from Word (ids such as "BodyText" or "a6") and
 * are kept as they are. Names read from ODT are ODF-encoded ("Text_20_body": _20_ is a space) and LibreOffice gives some of
 * Word's built-in styles names of its own ("Text body", "Quotations", "Contents 1"): those become Word's built-in style, so
 * Word and other editors treat them as theirs, and any other encoded name becomes an id of its letters and digits with the
 * decoded name as its display name. A name that could be a Word id (one word, nothing encoded: "Quotations", "Footnote") is
 * taken as LibreOffice's only while a document read from ODT is written ({@link #use}); in any other document it is a style
 * of its own and keeps its id.
 */
final class DocxStyleNames {
    /** Whether the document being written on this thread has ODT style names (the writers set it for one write). */
    private static final ThreadLocal<Boolean> ODF = new ThreadLocal<>();

    private record Style(String id, String name) {}

    /** LibreOffice's names (decoded) for styles Word has built in: Word's id and name. */
    private static final Map<String, Style> LIBRE_OFFICE = Map.ofEntries(
        Map.entry("Text body", new Style("BodyText", "Body Text")),
        Map.entry("Body Text", new Style("BodyText", "Body Text")),
        Map.entry("Quotations", new Style("Quote", "Quote")),
        Map.entry("Contents Heading", new Style("TOCHeading", "TOC Heading")),
        Map.entry("List Paragraph", new Style("ListParagraph", "List Paragraph")),
        Map.entry("Header", new Style("Header", "header")),
        Map.entry("Footer", new Style("Footer", "footer")),
        Map.entry("Footnote", new Style("FootnoteText", "footnote text")),
        Map.entry("Endnote", new Style("EndnoteText", "endnote text")),
        Map.entry("Caption", new Style("Caption", "caption")),
        Map.entry("Title", new Style("Title", "Title")),
        Map.entry("Subtitle", new Style("Subtitle", "Subtitle")),
        Map.entry("Strong Emphasis", new Style("Strong", "Strong")),
        Map.entry("Emphasis", new Style("Emphasis", "Emphasis")),
        Map.entry("Internet link", new Style("Hyperlink", "Hyperlink")));

    /** Word's built-in ids whose display name is not the id ("toc 1" and "heading 1" are lower case in Word). */
    private static final Map<String, String> WORD_NAMES = Map.ofEntries(
        Map.entry("BodyText", "Body Text"),
        Map.entry("BodyText2", "Body Text 2"),
        Map.entry("BodyText3", "Body Text 3"),
        Map.entry("BodyTextIndent", "Body Text Indent"),
        Map.entry("BlockText", "Block Text"),
        Map.entry("PlainText", "Plain Text"),
        Map.entry("ListParagraph", "List Paragraph"),
        Map.entry("NoSpacing", "No Spacing"),
        Map.entry("IntenseQuote", "Intense Quote"),
        Map.entry("TOCHeading", "TOC Heading"),
        Map.entry("FootnoteText", "footnote text"),
        Map.entry("EndnoteText", "endnote text"),
        Map.entry("Header", "header"),
        Map.entry("Footer", "footer"),
        Map.entry("Caption", "caption"));

    private static final Pattern ODF_ESCAPE = Pattern.compile("_([0-9A-Fa-f]{2,4})_");
    private static final Pattern CONTENTS = Pattern.compile("Contents ([1-9])");
    private static final Pattern TOC_ID = Pattern.compile("TOC([1-9])");

    private DocxStyleNames() {}

    /** Ends {@link #use}. */
    interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Takes the style names of {@code document} as ODT's or Word's until the result is closed: the DOCX writers call it once
     * per write, which runs on one thread.
     */
    static Scope use(PortableDocument document) {
        Boolean previous = ODF.get();
        ODF.set(document.odfStyleNames());
        return () -> {
            if (previous == null) {
                ODF.remove();
            } else {
                ODF.set(previous);
            }
        };
    }

    /** The Word style id of a model style name. */
    static String id(String name) {
        String decoded = decode(name);
        Style known = known(name, decoded);
        if (known != null) {
            return known.id();
        }
        Matcher contents = CONTENTS.matcher(decoded);
        if (contents.matches()) {
            return "TOC" + contents.group(1);
        }
        if (decoded.equals(name) && name.indexOf(' ') < 0) {
            return name;
        }
        StringBuilder id = new StringBuilder(decoded.length());
        for (char character : decoded.toCharArray()) {
            if (Character.isLetterOrDigit(character)) {
                id.append(character);
            }
        }
        return id.isEmpty() ? name : id.toString();
    }

    /** The display name (w:name) of a model style name. */
    static String name(String name) {
        String decoded = decode(name);
        Style known = known(name, decoded);
        if (known != null) {
            return known.name();
        }
        Matcher contents = CONTENTS.matcher(decoded);
        if (contents.matches()) {
            return "toc " + contents.group(1);
        }
        Matcher toc = TOC_ID.matcher(name);
        return toc.matches() ? "toc " + toc.group(1) : WORD_NAMES.getOrDefault(name, decoded);
    }

    /**
     * Word's id and name for LibreOffice's name of a built-in style: for a name that cannot be a Word id (encoded, or with a
     * space) always, for any other only in a document read from ODT.
     */
    private static Style known(String name, String decoded) {
        return Boolean.TRUE.equals(ODF.get()) || !decoded.equals(name) || name.indexOf(' ') >= 0 ? LIBRE_OFFICE.get(decoded) : null;
    }

    /** An ODF-encoded name decoded: _20_ is a space, _xx_ the character with that hexadecimal code (a lone surrogate, no character, stays encoded). */
    private static String decode(String name) {
        if (name.indexOf('_') < 0) {
            return name;
        }
        return ODF_ESCAPE.matcher(name).replaceAll(match -> {
            char decoded = (char) Integer.parseInt(match.group(1), 16);
            return Matcher.quoteReplacement(Character.isSurrogate(decoded) ? match.group() : String.valueOf(decoded));
        });
    }
}
