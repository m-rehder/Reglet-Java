package io.github.mrehder.reglet;

import java.util.Objects;

/**
 * A part of a formula (ADR-0031). The kinds are fixed: text, row, fraction, script, radical, n-ary
 * operator, delimiter.
 */
public abstract sealed class MathNode permits MathText, MathRow, MathFraction, MathScript, MathRadical, MathNary, MathDelimiter {
    /** The most nodes in one formula. */
    public static final int MAX_NODES = 2000;
    /** The deepest nesting of one formula. */
    public static final int MAX_DEPTH = 40;

    private final int nodeCount;
    private final int depth;

    /** Counts the children (null entries are skipped) and enforces the limits. */
    MathNode(MathNode... children) {
        int count = 1;
        int levels = 1;
        for (MathNode child : children) {
            if (child == null) {
                continue;
            }
            count += child.nodeCount;
            levels = Math.max(levels, child.depth + 1);
        }
        if (count > MAX_NODES || levels > MAX_DEPTH) {
            throw new IllegalArgumentException("A formula has at most " + MAX_NODES + " nodes and " + MAX_DEPTH + " levels.");
        }
        nodeCount = count;
        depth = levels;
    }

    /** Internal API: the number of nodes in this part, itself included. */
    public int nodeCount() {
        return nodeCount;
    }

    /** Internal API: the levels of this part, itself included. */
    public int depth() {
        return depth;
    }

    static <T extends MathNode> T need(T node, String name) {
        return Objects.requireNonNull(node, name);
    }
}
