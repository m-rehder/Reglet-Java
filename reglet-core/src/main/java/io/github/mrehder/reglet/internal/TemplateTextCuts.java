package io.github.mrehder.reglet.internal;

import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * The text of consecutive nodes while placeholders are cut out from the right. The offsets stay valid in
 * that order and shortened texts are written once at the end, because copying a long text for every
 * placeholder would cost quadratic time. Internal API.
 */
public final class TemplateTextCuts {
    /** A cut: its first and last node and the text behind it in the last node. */
    public record Cut(int first, int last, String suffix) {}

    private final List<String> texts;
    private final int[] offsets;
    private final int[] kept;

    public TemplateTextCuts(List<String> texts) {
        this.texts = texts;
        this.offsets = new int[texts.size() + 1];
        this.kept = new int[texts.size()];
        for (int index = 0; index < texts.size(); index++) {
            offsets[index + 1] = offsets[index] + texts.get(index).length();
            kept[index] = texts.get(index).length();
        }
    }

    /** Cuts a range and returns its nodes and the text behind it in the last node. */
    public Cut cut(int start, int end) {
        int first = nodeEndingAt(start + 1);
        int last = nodeEndingAt(end);
        int skip = end - offsets[last];
        String suffix = texts.get(last).substring(skip, skip + Math.max(0, kept[last] - skip));
        kept[first] = start - offsets[first];
        for (int index = first + 1; index <= last; index++) {
            kept[index] = 0;
        }
        return new Cut(first, last, suffix);
    }

    /** Hands every shortened text to the caller. */
    public void apply(BiConsumer<Integer, String> write) {
        for (int index = 0; index < kept.length; index++) {
            if (kept[index] != texts.get(index).length()) {
                write.accept(index, texts.get(index).substring(0, kept[index]));
            }
        }
    }

    /** The first node that ends at or after the position; the last node when none does. */
    private int nodeEndingAt(int position) {
        int index = Arrays.binarySearch(offsets, 1, offsets.length, position);
        if (index < 0) {
            return Math.min(~index - 1, kept.length - 1);
        }
        // Empty texts share an offset: the first one that reaches the position counts.
        while (index > 1 && offsets[index - 1] == position) {
            index--;
        }
        return index - 1;
    }
}
