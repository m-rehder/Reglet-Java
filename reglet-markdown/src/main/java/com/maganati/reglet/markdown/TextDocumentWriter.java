package com.maganati.reglet.markdown;

import com.maganati.reglet.AlignmentTab;
import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.DocumentFormatWriter;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Field;
import com.maganati.reglet.FormField;
import com.maganati.reglet.FormFieldKind;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.DocumentLimits;
import com.maganati.reglet.internal.ListCounters;
import com.maganati.reglet.internal.PlacedShape;
import com.maganati.reglet.internal.ShapeGroup;
import com.maganati.reglet.internal.TableScan;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.WriterOutput;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Writes a {@link PortableDocument} as UTF-8 plain text (ADR-0053), as Word saves plain text: a line per paragraph
 * and heading, list items with their bullet (•) or number, table cells separated by tabs, a form feed for a page break.
 * Images and other content without text are reported.
 */
public final class TextDocumentWriter implements DocumentFormatWriter {
    /** Creates the writer. */
    public TextDocumentWriter() {}

    @Override
    public WriteResult write(PortableDocument document, OutputStream output) throws IOException {
        return write(document, output, null);
    }

    /** Writes the document as plain text to the stream; null options use {@link TextWriteOptions#DEFAULT}. */
    public WriteResult write(PortableDocument document, OutputStream output, TextWriteOptions options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Cancellation.check();
        TextWriteOptions effective = options != null ? options : TextWriteOptions.DEFAULT;
        DocumentLimits.enforce(document, effective.limits());
        List<WriteWarning> warnings = new ArrayList<>();
        UnsupportedFeatureHandler handler = new UnsupportedFeatureHandler(effective.unsupportedContent(), warnings);
        return WriterOutput.write(output, stream -> {
            TableScan.reportEmptyTables(document, handler, "Text");
            Builder builder = new Builder(document, handler);
            for (Section section : document.sections()) {
                builder.blocks(section.blocks(), "");
            }
            stream.write(builder.text.toString().getBytes(StandardCharsets.UTF_8));
            return null;
        }, warnings, effective);
    }

    private static final class Builder {
        private final PortableDocument document;
        private final UnsupportedFeatureHandler handler;
        private final ListCounters counters = new ListCounters();
        private StringBuilder text = new StringBuilder();
        private int depth;

        Builder(PortableDocument document, UnsupportedFeatureHandler handler) {
            this.document = document;
            this.handler = handler;
        }

        private void report(String what) {
            handler.reportOnce("Text: " + what + " is not written.");
        }

        private void line(String prefix, String line) {
            text.append(prefix).append(line).append('\n');
        }

        void blocks(List<? extends Block> blocks, String first) {
            Cancellation.check();
            String prefix = first;
            for (Block block : blocks) {
                switch (block) {
                    case Paragraph paragraph -> {
                        line(prefix, inlines(paragraph.inlines()));
                        prefix = continuation(prefix);
                    }
                    case Heading heading -> {
                        line(prefix, inlines(heading.inlines()));
                        prefix = continuation(prefix);
                    }
                    case ListBlock list -> list(list, prefix);
                    case TableBlock table -> {
                        for (TableRow row : table.rows()) {
                            line(prefix, row.cells().stream().map(this::cell).collect(Collectors.joining("\t")));
                        }
                    }
                    case PageBreak pageBreak -> text.append('\f');
                    case ColumnBreak columnBreak -> { }
                    case ImageBlock image -> report("an image");
                    case FormField field when field.kind() == FormFieldKind.TEXT || field.kind() == FormFieldKind.DROP_DOWN -> {
                        if (field.value() != null && !field.value().isEmpty()) {
                            line(prefix, lineEndings(field.value()));
                        }
                    }
                    case DrawingShape shape when shape.content() != null -> blocks(shape.content(), continuation(prefix));
                    case ShapeGroup group -> blocks(group.shapes().stream().map(PlacedShape::shape).toList(), continuation(prefix));
                    case TableOfContents contents when contents.entries() != null -> {
                        if (contents.title() != null && !contents.title().isEmpty()) {
                            line(prefix, contents.title());
                        }
                        blocks(contents.entries(), continuation(prefix));
                    }
                    default -> report(block.getClass().getSimpleName());
                }
            }
        }

        private void list(ListBlock list, String prefix) {
            // Inside an item a list takes the item's indentation; at the top its nesting level gives it.
            String indent = prefix.isEmpty() ? "\t".repeat(list.nestingLevel() - 1) : continuation(prefix);

            // The number follows the level's format and start, and continues a list of the same definition.
            // A list without a definition stays a bullet list, as before.
            NumberingDefinition definition = document.numbering().stream().filter(each -> each.name().equals(list.numberingName())).findFirst().orElse(null);
            int level = Math.clamp(Math.max(list.nestingLevel(), depth + 1), 1, NumberingDefinition.MAX_LEVELS);
            int parent = depth;
            depth = level;
            for (ListItem item : list.items()) {
                blocks(item.blocks(), indent + (definition == null ? "•" : counters.next(definition, level - 1, "•")) + "\t");
            }
            depth = parent;
        }

        /** A cell is one line: its paragraphs, lists, nested tables and boxes one after the other. */
        private String cell(TableCell cell) {
            StringBuilder outer = text;
            text = new StringBuilder();
            blocks(cell.blocks(), "");
            String lines = text.toString().replace('\t', ' ');
            text = outer;
            return Arrays.stream(lines.split("[\n\f]")).filter(line -> !line.isEmpty()).collect(Collectors.joining(" "));
        }

        /** The indentation of the lines after a list item's first: its tabs, without the marker. */
        private static String continuation(String prefix) {
            return "\t".repeat((int) prefix.chars().filter(c -> c == '\t').count());
        }

        /** .NET {@code ReplaceLineEndings("\n")}. */
        private static String lineEndings(String value) {
            return value.replaceAll("\r\n|[\r\f\\x85\\u2028\\u2029]", "\n");
        }

        private String inlines(List<Inline> inlines) {
            StringBuilder line = new StringBuilder();
            for (Inline inline : inlines) {
                switch (inline) {
                    case TextRun run -> line.append(run.text().replace("\r\n", "\n"));
                    case Hyperlink link -> line.append(inlines(link.inlines()));
                    case Field field when field.result() != null -> line.append(lineEndings(field.result()));
                    // The page number the source shows (the plain text has no pages of its own).
                    case com.maganati.reglet.PageRefField page when page.result() != null -> line.append(page.result());
                    // The value the field shows, as the PDF writer resolves it.
                    case com.maganati.reglet.DocVariableField variable when document.metadata().variables() != null
                            && document.metadata().variables().containsKey(variable.name()) -> line.append(lineEndings(document.metadata().variables().get(variable.name())));
                    case AlignmentTab tab -> line.append('\t');
                    case Bookmark bookmark -> { }
                    case BookmarkEnd end -> { }
                    case InlineImage image -> report("an image");
                    default -> report(inline.getClass().getSimpleName());
                }
            }
            return line.toString();
        }
    }
}
