package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Format-neutral content that is bound to a template placeholder when writing: either
 * {@link TemplateContentKind#INLINE} (within a paragraph) or {@link TemplateContentKind#BLOCK} (its own
 * paragraph area); the other collection is empty. The content is an immutable snapshot; the writers
 * apply it in the placeholder's style.
 */
public final class TemplateContent {
    private final TemplateContentKind kind;
    private final List<Inline> inlines;
    private final List<Block> blocks;

    private TemplateContent(TemplateContentKind kind, List<Inline> inlines, List<Block> blocks) {
        this.kind = kind;
        this.inlines = inlines;
        this.blocks = blocks;
    }

    /** The kind of content. */
    public TemplateContentKind kind() {
        return kind;
    }

    /** The inline content for {@link TemplateContentKind#INLINE}, otherwise empty. */
    public List<Inline> inlines() {
        return inlines;
    }

    /** The block content for {@link TemplateContentKind#BLOCK}, otherwise empty. */
    public List<Block> blocks() {
        return blocks;
    }

    /** Creates inline content from exactly one element. */
    public static TemplateContent fromInline(Inline inline) {
        return new TemplateContent(TemplateContentKind.INLINE, List.of(Objects.requireNonNull(inline, "inline")), List.of());
    }

    /** Creates inline content from several elements (also empty). */
    public static TemplateContent fromInlines(Collection<? extends Inline> inlines) {
        return new TemplateContent(TemplateContentKind.INLINE, List.copyOf(inlines), List.of());
    }

    /** Creates block content from exactly one element. */
    public static TemplateContent fromBlock(Block block) {
        return new TemplateContent(TemplateContentKind.BLOCK, List.of(), List.of(Objects.requireNonNull(block, "block")));
    }

    /** Creates block content from several elements (also empty). */
    public static TemplateContent fromBlocks(Collection<? extends Block> blocks) {
        return new TemplateContent(TemplateContentKind.BLOCK, List.of(), List.copyOf(blocks));
    }
}
