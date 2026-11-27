package io.github.mrehder.reglet;

/**
 * Progress of a write operation (phase AE, AE01).
 *
 * @param step the step that is being progressed (currently {@code section})
 * @param completed number of completed units
 * @param total total number of units
 */
public record WriteProgress(String step, int completed, int total) {}
