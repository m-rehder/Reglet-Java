package io.github.mrehder.reglet;

/** The symbol of a {@link FlowNode} (ADR-0030). */
public enum FlowNodeKind {
    /** A step: a rectangle. */
    PROCESS,
    /** A decision: a diamond. */
    DECISION,
    /** Start or end: a pill. */
    TERMINATOR,
    /** Input or output: a parallelogram. */
    INPUT_OUTPUT,
}
