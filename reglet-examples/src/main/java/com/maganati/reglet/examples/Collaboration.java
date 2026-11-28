package com.maganati.reglet.examples;

import com.maganati.reglet.Block;
import com.maganati.reglet.Comment;
import com.maganati.reglet.CommentEnd;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TrackedChange;
import com.maganati.reglet.TrackedChangeEnd;
import com.maganati.reglet.TrackedChangeKind;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** Working together: comments with replies and tracked changes. */
public final class Collaboration {
    private static final OffsetDateTime MONDAY = OffsetDateTime.of(2026, 3, 2, 9, 30, 0, 0, ZoneOffset.ofHours(1));

    private Collaboration() {}

    /** The examples of this category. */
    public static List<Example> all() {
        return List.of(
            Example.of("collaboration", "comments", "Comments on a word and a sentence, a reply and a resolved comment.", Collaboration::comments),
            Example.of("collaboration", "tracked-changes", "Insertions and deletions by two authors that Word and LibreOffice can accept or reject.",
                Collaboration::trackedChanges));
    }

    private static PortableDocument comments() {
        Comment reply = new Comment(2, "Tom Weber", "Yes, the venue confirmed it today.").withInitials("TW").withDate(MONDAY.plusHours(2));
        Comment question = new Comment(1, "Anna Berg", "Is this date confirmed?").withInitials("AB").withDate(MONDAY).withReplies(List.of(reply));
        Comment done = new Comment(3, "Tom Weber", "Fixed the spelling.").withInitials("TW").withDate(MONDAY.plusHours(3)).withResolved(true);
        List<Block> blocks = List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Team meeting")),
            new Paragraph(List.of(new TextRun("The next meeting is on "), question, new TextRun("12 March"), new CommentEnd(1), new TextRun(" in room 4."))),
            new Paragraph(List.of(done, new TextRun("Please bring the quarterly figures."), new CommentEnd(3))));
        return new PortableDocument(new DocumentMetadata().withTitle("Comments"), new Section(blocks));
    }

    private static PortableDocument trackedChanges() {
        List<Block> blocks = List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Contract draft")),
            new Paragraph(List.of(
                new TextRun("The supplier delivers within "),
                new TrackedChange(1, TrackedChangeKind.DELETION, "Anna Berg").withDate(MONDAY), new TextRun("30"), new TrackedChangeEnd(1),
                new TrackedChange(2, TrackedChangeKind.INSERTION, "Anna Berg").withDate(MONDAY), new TextRun("14"), new TrackedChangeEnd(2),
                new TextRun(" days of the order."))),
            new Paragraph(List.of(
                new TextRun("Payment is due "),
                new TrackedChange(3, TrackedChangeKind.INSERTION, "Tom Weber").withDate(MONDAY.plusDays(1)), new TextRun("30 days "), new TrackedChangeEnd(3),
                new TextRun("after delivery."))));
        return new PortableDocument(new DocumentMetadata().withTitle("Tracked changes"), new Section(blocks));
    }
}
