package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.CharacterStyle;
import io.github.mrehder.reglet.ParagraphStyle;
import java.util.List;

/**
 * Compares the named styles of a model with the styles that were read from the source package. The
 * writers use the result to keep the source definitions when the reader has not changed them (phase AC,
 * AC01). Internal API.
 */
public final class NamedStyleComparer {
    private NamedStyleComparer() {}

    /**
     * Whether the named styles of the model are the ones of the source package. The C# original compares a
     * text key of every property; {@link ParagraphStyle#equals} covers the same properties.
     */
    public static boolean unchanged(List<ParagraphStyle> model, List<ParagraphStyle> source) {
        return source != null && model.equals(source);
    }

    /** Whether the character styles of the model are the ones of the source package (the same instances). */
    public static boolean characterStylesUnchanged(List<CharacterStyle> model, List<CharacterStyle> source) {
        if (source == null || model.size() != source.size()) {
            return false;
        }
        for (int index = 0; index < model.size(); index++) {
            if (model.get(index) != source.get(index)) {
                return false;
            }
        }
        return true;
    }
}
