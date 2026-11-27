package io.github.mrehder.reglet;

/**
 * Content statistics of a document (phase AE, AE02): counts of the model elements and of the text.
 *
 * @param sections number of sections
 * @param blocks number of top-level blocks (including the bands)
 * @param paragraphs number of paragraphs
 * @param headings number of headings
 * @param lists number of lists
 * @param listItems number of list items
 * @param tables number of tables
 * @param tableRows number of table rows
 * @param tableCells number of table cells
 * @param images number of images
 * @param words number of words (whitespace separated)
 * @param characters number of characters
 */
public record DocumentStatistics(int sections, int blocks, int paragraphs, int headings, int lists, int listItems,
    int tables, int tableRows, int tableCells, int images, int words, int characters) {}
