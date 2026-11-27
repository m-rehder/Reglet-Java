package io.github.mrehder.reglet;

/**
 * A found occurrence of a search text (phase AH).
 *
 * @param sectionIndex the index of the section in which the occurrence was found
 * @param block the block that contains the occurrence
 * @param run the text run that contains the occurrence
 * @param index the position of the occurrence inside the text of the run (UTF-16 units, as in .NET)
 * @param length the length of the found text
 * @param text the found text
 */
public record TextMatch(int sectionIndex, Block block, TextRun run, int index, int length, String text) {}
