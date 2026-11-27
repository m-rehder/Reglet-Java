package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;

/** Text in a cell with runs of their own font, such as a bold label followed by normal text. */
public final class RichText {
    private final List<RichTextRun> runs;

    /**
     * Creates rich text from runs.
     *
     * @throws IllegalArgumentException there is no run
     */
    public RichText(Collection<RichTextRun> runs) {
        this.runs = List.copyOf(runs);
        if (this.runs.isEmpty()) {
            throw new IllegalArgumentException("Rich text needs at least one run.");
        }
    }

    /** Creates rich text from runs. */
    public RichText(RichTextRun... runs) {
        this(List.of(runs));
    }

    /** The runs. */
    public List<RichTextRun> runs() {
        return runs;
    }

    /** The plain text of all runs. */
    @Override
    public String toString() {
        StringBuilder builder = new StringBuilder();
        for (RichTextRun run : runs) {
            builder.append(run.text());
        }
        return builder.toString();
    }
}
