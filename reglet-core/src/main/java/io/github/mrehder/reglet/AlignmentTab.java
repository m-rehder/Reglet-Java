package io.github.mrehder.reglet;

import java.util.Objects;

/**
 * An alignment tab ({@code w:ptab}): the text after it is aligned left, centered or right in the text
 * area, whatever the tab stops of the paragraph are. DOCX writes and reads it as it is. ODT and PDF have
 * no such tab; they write a normal tab and a tab stop at the position it stands for.
 */
public final class AlignmentTab extends Inline {
    private final TabStopAlignment alignment;
    private final TabStopLeader leader;
    private final AlignmentTabRelativeTo relativeTo;

    /** Creates an alignment tab without leader, measured from the margins. */
    public AlignmentTab(TabStopAlignment alignment) {
        this(alignment, TabStopLeader.NONE, AlignmentTabRelativeTo.MARGIN);
    }

    /**
     * Creates an alignment tab.
     *
     * @throws IllegalArgumentException the alignment is not left, center or right
     */
    public AlignmentTab(TabStopAlignment alignment, TabStopLeader leader, AlignmentTabRelativeTo relativeTo) {
        if (alignment != TabStopAlignment.LEFT && alignment != TabStopAlignment.CENTER && alignment != TabStopAlignment.RIGHT) {
            throw new IllegalArgumentException("An alignment tab is left, center or right.");
        }
        this.alignment = alignment;
        this.leader = Objects.requireNonNull(leader, "leader");
        this.relativeTo = Objects.requireNonNull(relativeTo, "relativeTo");
    }

    /** Where the text after the tab sits. */
    public TabStopAlignment alignment() {
        return alignment;
    }

    /** The leader before the text. */
    public TabStopLeader leader() {
        return leader;
    }

    /** What the position is measured from. */
    public AlignmentTabRelativeTo relativeTo() {
        return relativeTo;
    }
}
